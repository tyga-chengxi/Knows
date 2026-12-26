package com.ruoyi.knows.service.rag;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.ai.gateway.AiRerankRequest;
import com.ruoyi.knows.ai.gateway.AiRerankResult;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * DashScope 文本重排（gte-rerank）
 *
 * 在「混合召回粗排」之后加一层精排：召回窗口 topN → 模型重排 → 取 topK 注入 Prompt，
 * 用于修正纯向量+关键词融合分在相关性排序上的偏差（关键词分对长文本过于粗糙）。
 *
 * 降级策略（与项目既有"向量挂了降关键词"一致，重排是增强而非必需）：
 *   未配置 api-key / 请求超时 / 非 2xx / 响应结构异常 → 返回 null，调用方保持粗排顺序，主链路不受影响。
 *   超时用短超时（默认 800ms）+ 独立连接工厂，避免重排拖慢首字延迟。
 *
 * 配置：
 *   spring.ai.dashscope.api-key  复用 DashScope 密钥（与对话/向量化同一把）
 *   knows.rag.rerank-model      默认 gte-rerank-v2
 *   knows.rag.rerank-timeout-ms 默认 800
 *
 * @author ruoyi
 */
@Slf4j
@Component
public class DashScopeReranker {

    /** DashScope 文本重排 REST 端点 */
    private static final String RERANK_URL =
            "https://dashscope.aliyuncs.com/api/v1/services/rerank/text-rerank/text-rerank";

    /** 单篇文档送入重排的最大字符数（控制请求体量） */
    private static final int DOC_MAX_CHARS = 2000;

    @Value("${spring.ai.dashscope.api-key:}")
    private String apiKey;

    @Value("${knows.rag.rerank-model:gte-rerank-v2}")
    private String model;

    @Value("${knows.rag.rerank-timeout-ms:800}")
    private int timeoutMs;

    private RestClient restClient;

    @PostConstruct
    void init() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        // 短超时：重排属于增强环节，宁可放弃也不拖慢首字
        factory.setConnectTimeout(timeoutMs);
        factory.setReadTimeout(timeoutMs);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    /** 是否可用（未配置密钥即视为关闭，调用方跳过重排） */
    public boolean isEnabled() {
        return StringUtils.isNotBlank(apiKey);
    }

    public String getModel() {
        return model;
    }

    public int getTimeoutMs() {
        return timeoutMs;
    }

    /**
     * 面向 M2 AI Gateway / HybridRagEngine 的结构化重排入口：
     * 超时、未配置密钥或上游异常时返回 {@code degraded=true}，不抛异常阻断检索主链路。
     */
    public AiRerankResult rerankResult(AiRerankRequest request) {
        if (request == null) {
            return AiRerankResult.degraded(0L, "invalid_request");
        }
        if (!isEnabled()) {
            return AiRerankResult.degraded(0L, "rerank_disabled");
        }
        long start = System.currentTimeMillis();
        int[] order = rerank(request.query(), request.documents(), request.topN());
        long latency = System.currentTimeMillis() - start;
        if (order == null || order.length == 0) {
            return AiRerankResult.degraded(latency, "rerank_failed");
        }
        return AiRerankResult.success(order, "dashscope", model, latency);
    }

    /**
     * 重排：返回按相关性降序的候选下标（长度 = min(topN, documents.size())）
     * 任何异常/异常结构返回 null，由调用方保持粗排顺序
     *
     * @param query     用户查询文本
     * @param documents 候选文档正文（与粗排窗口同序）
     * @param topN      需要返回的条数
     */
    public int[] rerank(String query, List<String> documents, int topN) {
        if (!isEnabled() || documents == null || documents.isEmpty() || topN <= 0) {
            return null;
        }
        try {
            Map<String, Object> input = new HashMap<>();
            input.put("query", query);
            input.put("documents", truncateDocs(documents));

            Map<String, Object> parameters = new HashMap<>();
            parameters.put("return_documents", false);
            parameters.put("top_n", Math.min(topN, documents.size()));

            Map<String, Object> body = new HashMap<>();
            body.put("model", model);
            body.put("input", input);
            body.put("parameters", parameters);

            String resp = restClient.post()
                    .uri(RERANK_URL)
                    .header("Authorization", "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);

            return parseOrder(resp, topN);
        } catch (Exception e) {
            log.warn("[重排] 调用失败，本次保持粗排顺序: {}", e.getMessage());
            return null;
        }
    }

    /** 解析 {output:{results:[{index,relevance_score}]}} → 按分数降序的下标数组 */
    private int[] parseOrder(String resp, int topN) {
        if (StringUtils.isBlank(resp)) {
            return null;
        }
        JSONObject root = JSON.parseObject(resp);
        JSONObject output = root == null ? null : root.getJSONObject("output");
        JSONArray results = output == null ? null : output.getJSONArray("results");
        if (results == null || results.isEmpty()) {
            return null;
        }
        List<JSONObject> items = new ArrayList<>(results.size());
        for (int i = 0; i < results.size(); i++) {
            JSONObject item = results.getJSONObject(i);
            if (item != null && item.get("index") != null) {
                items.add(item);
            }
        }
        if (items.isEmpty()) {
            return null;
        }
        items.sort((a, b) -> Double.compare(
                b.getDoubleValue("relevance_score"), a.getDoubleValue("relevance_score")));
        int n = Math.min(topN, items.size());
        int[] order = new int[n];
        for (int i = 0; i < n; i++) {
            order[i] = items.get(i).getIntValue("index");
        }
        return order;
    }

    private List<String> truncateDocs(List<String> documents) {
        List<String> docs = new ArrayList<>(documents.size());
        for (String doc : documents) {
            String d = doc == null ? "" : doc;
            docs.add(d.length() > DOC_MAX_CHARS ? d.substring(0, DOC_MAX_CHARS) : d);
        }
        return docs;
    }
}
