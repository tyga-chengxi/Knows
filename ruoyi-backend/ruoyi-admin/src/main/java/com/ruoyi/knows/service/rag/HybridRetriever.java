package com.ruoyi.knows.service.rag;

import com.ruoyi.knows.rag.RagRetrievalResult;
import com.ruoyi.knows.rag.retrieve.HybridRagEngine;
import com.ruoyi.knows.rag.retrieve.KnowledgeVisibilityFilter;
import com.ruoyi.knows.rag.retrieve.RagChunkReadDao;
import com.ruoyi.knows.rag.retrieve.RagChunkRecord;
import com.ruoyi.knows.rag.retrieve.RagContextFormatter;
import com.ruoyi.knows.rag.retrieve.RagRetrieveOptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 混合检索向后兼容门面（委托 {@link HybridRagEngine}）。
 *
 * <p>保留既有 {@code RetrievalResult} 签名以兼容旧对话链路与隔离测试；
 * 彻底移除旧版 {@code (dot+1)/2} 错误映射与无上限全表扫描。当 {@code knows.rag.qdrant.enabled=false}
 * 且新切片表尚无数据时，安全降级到有界关键词模式。</p>
 */
@Component
public class HybridRetriever {

    private static final Logger log = LoggerFactory.getLogger(HybridRetriever.class);

    private static final int DEFAULT_LEGACY_TOP_K = 3;
    private static final Set<String> STOP_WORDS = Set.of(
            "什么", "如何", "怎么", "为什么", "哪些", "请", "介绍", "一下",
            "面试", "中", "的", "了", "和", "与", "及", "是", "在", "有"
    );

    private final HybridRagEngine engine;
    private final RagChunkReadDao readDao;
    private final KnowledgeVisibilityFilter visibilityFilter;
    private final RagContextFormatter contextFormatter;

    @Value("${knows.rag.qdrant.enabled:false}")
    private boolean qdrantEnabled;

    public HybridRetriever(HybridRagEngine engine,
                           RagChunkReadDao readDao,
                           KnowledgeVisibilityFilter visibilityFilter,
                           RagContextFormatter contextFormatter) {
        this.engine = engine;
        this.readDao = readDao;
        this.visibilityFilter = visibilityFilter;
        this.contextFormatter = contextFormatter;
    }

    /** 兼容旧版检索结果结构（items 含 title/content/source/knowledgeId） */
    public record RetrievalResult(List<Map<String, Object>> items, long retrieveMs, long rerankMs, boolean reranked) {
        public static RetrievalResult empty() {
            return new RetrievalResult(List.of(), 0, 0, false);
        }
    }

    /** 生产路径：使用配置默认候选窗口与重排开关 */
    public RetrievalResult retrieve(String userText, Long userId, Long careerId) {
        return retrieve(userText, userId, careerId, engine.defaultCandidateLimit(), engine.defaultRerankEnabled());
    }

    /** 默认候选窗口上限（透出给评测配置与监控） */
    public int defaultCandidateLimit() {
        return engine.defaultCandidateLimit();
    }

    /** 生产路径：使用配置默认参数返回完整 M2 检索结果（含引用、不可信边界上下文与降级标记） */
    public RagRetrievalResult retrieveDetailed(String userText, Long userId, Long careerId) {
        if (userText == null || userText.isBlank()) {
            return RagRetrievalResult.empty();
        }
        return retrieveDetailed(userText, userId, careerId,
                engine.defaultCandidateLimit(), HybridRagEngine.DEFAULT_TOP_K, engine.defaultRerankEnabled());
    }

    /** 完整 M2 检索结果（含引用、不可信边界上下文、降级标记与越权拦截计数） */
    public RagRetrievalResult retrieveDetailed(String userText, Long userId, Long careerId,
                                               int limit, int topK, boolean useRerank) {
        RagRetrieveOptions opts = RagRetrieveOptions.of(limit, topK, useRerank, engine.defaultMinCosine());
        RagRetrievalResult result = engine.retrieve(userText, userId, careerId, opts);
        if (!qdrantEnabled && result.items().isEmpty() && userText != null && !userText.isBlank()) {
            return fallbackLegacyKeyword(userText, userId, careerId, limit, topK, result);
        }
        return result;
    }

    /** 兼容重载：拒绝负数与全表扫描；qdrant 关闭时支持有界关键词降级 */
    public RetrievalResult retrieve(String userText, Long userId, Long careerId, int limit, boolean useRerank) {
        if (limit < 0) {
            throw new IllegalArgumentException("candidateLimit 不能小于 0，禁止全表扫描");
        }
        int effectiveLimit = limit;
        if (limit == 0) {
            if (qdrantEnabled) {
                HybridRagEngine.validateBounds(limit, DEFAULT_LEGACY_TOP_K);
            }
            effectiveLimit = engine.defaultCandidateLimit();
            log.warn("[RAG-Facade] qdrant 未启用兼容模式收到 limit=0，拒绝全表扫描并收敛为有界窗口={}", effectiveLimit);
        }
        if (userText == null || userText.isBlank()) {
            return RetrievalResult.empty();
        }
        RagRetrievalResult detailed = retrieveDetailed(
                userText, userId, careerId, effectiveLimit, DEFAULT_LEGACY_TOP_K, useRerank);
        return new RetrievalResult(detailed.items(), detailed.retrieveMs(), detailed.rerankMs(), detailed.reranked());
    }

    private RagRetrievalResult fallbackLegacyKeyword(String query, Long userId, Long careerId,
                                                     int limit, int topK, RagRetrievalResult primary) {
        long start = System.currentTimeMillis();
        List<String> keywords = extractKeywords(query);
        if (keywords.isEmpty()) {
            return primary;
        }
        List<RagChunkRecord> raw = readDao.searchLegacyKnowledge(keywords, userId, careerId, limit);
        List<RagChunkRecord> visible = visibilityFilter.filterLegacyRecords(raw, userId, careerId);
        if (visible.isEmpty()) {
            return primary;
        }
        List<RagChunkRecord> top = visible.size() <= topK ? visible : visible.subList(0, topK);
        RagContextFormatter.FormattedRagContext formatted = contextFormatter.format(top, Map.of());
        long totalMs = primary.retrieveMs() + (System.currentTimeMillis() - start);
        return new RagRetrievalResult(formatted.items(), formatted.citations(), formatted.formattedContext(),
                totalMs, primary.rerankMs(), false, primary.degraded(), primary.degradeReason(),
                primary.visibilityFilteredCount());
    }

    private List<String> extractKeywords(String text) {
        String[] tokens = text.split("[\\s，。！？、；：,.!?;:\\n]+");
        List<String> out = new ArrayList<>();
        for (String token : tokens) {
            String t = token.trim();
            if (t.length() >= 2 && !STOP_WORDS.contains(t)) {
                out.add(t);
            }
        }
        if (out.isEmpty() && !text.isBlank()) {
            out.add(text.trim());
        }
        out.sort(Comparator.comparingInt(String::length).reversed());
        return new ArrayList<>(new LinkedHashSet<>(out));
    }
}
