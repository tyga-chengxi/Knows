package com.ruoyi.knows.rag.store;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.knows.rag.VectorPoint;
import com.ruoyi.knows.rag.VectorSearchHit;
import com.ruoyi.knows.rag.VectorStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 基于 Spring {@link RestClient} 的 Qdrant HTTP REST 向量存储适配器（端口 :6333）。
 *
 * <p>零 gRPC/protobuf 依赖冲突；支持 {@code QDRANT_API_KEY}、Cosine 距离、
 * 可见性 payload 索引与别名原子切换；严格不打印 API Key 或文档正文。</p>
 */
public class QdrantHttpVectorStore implements VectorStore {

    private static final Logger log = LoggerFactory.getLogger(QdrantHttpVectorStore.class);
    private static final int UPSERT_CHUNK_SIZE = 128;
    private static final int DELETE_CHUNK_SIZE = 256;
    private static final int SCROLL_PAGE_SIZE = 256;

    private final RestClient restClient;

    public QdrantHttpVectorStore(String baseUrl, String apiKey, int timeoutMs) {
        this(buildRestClient(baseUrl, apiKey, timeoutMs));
    }

    public QdrantHttpVectorStore(RestClient restClient) {
        if (restClient == null) {
            throw new IllegalArgumentException("RestClient 不能为空");
        }
        this.restClient = restClient;
    }

    private static RestClient buildRestClient(String baseUrl, String apiKey, int timeoutMs) {
        String normalizedUrl = normalizeBaseUrl(baseUrl);
        int effectiveTimeout = timeoutMs > 0 ? timeoutMs : 3000;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(effectiveTimeout);
        factory.setReadTimeout(effectiveTimeout);

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(normalizedUrl)
                .requestFactory(factory);
        if (apiKey != null && !apiKey.isBlank()) {
            builder.defaultHeader("api-key", apiKey.trim());
        }
        return builder.build();
    }

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public void ensureCollection(String collectionName, int vectorDim) {
        requireCollectionName(collectionName);
        if (vectorDim <= 0) {
            throw new IllegalArgumentException("vectorDim 必须为正整数");
        }
        if (!collectionExists(collectionName)) {
            Map<String, Object> vectors = Map.of("size", vectorDim, "distance", "Cosine");
            Map<String, Object> body = Map.of("vectors", vectors);
            try {
                restClient.put()
                        .uri("/collections/{name}", collectionName)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(JSON.toJSONString(body))
                        .retrieve()
                        .toBodilessEntity();
                log.info("已创建 Qdrant 集合 collection={} dim={} distance=Cosine", collectionName, vectorDim);
            } catch (HttpClientErrorException e) {
                if (e.getStatusCode().value() != 409) {
                    throw e;
                }
            }
        }
        ensurePayloadIndex(collectionName, "owner_id", "integer");
        ensurePayloadIndex(collectionName, "is_public", "keyword");
        ensurePayloadIndex(collectionName, "status", "keyword");
        ensurePayloadIndex(collectionName, "career_id", "integer");
        ensurePayloadIndex(collectionName, "doc_id", "integer");
    }

    @Override
    public void upsertBatch(String collectionName, List<VectorPoint> points) {
        requireCollectionName(collectionName);
        if (points == null || points.isEmpty()) {
            return;
        }
        for (int start = 0; start < points.size(); start += UPSERT_CHUNK_SIZE) {
            int end = Math.min(start + UPSERT_CHUNK_SIZE, points.size());
            List<Map<String, Object>> payloadPoints = new ArrayList<>(end - start);
            for (int i = start; i < end; i++) {
                VectorPoint p = points.get(i);
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", p.chunkId());
                item.put("vector", toFloatList(p.vector()));
                item.put("payload", p.payload());
                payloadPoints.add(item);
            }
            restClient.put()
                    .uri("/collections/{name}/points?wait=true", collectionName)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(JSON.toJSONString(Map.of("points", payloadPoints)))
                    .retrieve()
                    .toBodilessEntity();
        }
    }

    @Override
    public List<VectorSearchHit> searchDense(String collectionName, float[] queryVector,
                                             Long userId, Long careerId, int limit, double minCosine) {
        requireCollectionName(collectionName);
        if (queryVector == null || queryVector.length == 0) {
            throw new IllegalArgumentException("查询向量不能为空");
        }
        if (limit <= 0) {
            throw new IllegalArgumentException("limit 必须大于 0");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("vector", toFloatList(queryVector));
        body.put("limit", limit);
        body.put("score_threshold", minCosine);
        body.put("with_payload", false);
        body.put("with_vector", false);
        body.put("filter", buildSearchFilter(userId, careerId));

        String raw;
        try {
            raw = restClient.post()
                    .uri("/collections/{name}/points/search", collectionName)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(JSON.toJSONString(body))
                    .retrieve()
                    .body(String.class);
        } catch (HttpClientErrorException e) {
            if (isNotFound(e)) {
                return List.of();
            }
            throw e;
        }
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        JSONObject root = JSON.parseObject(raw);
        JSONArray result = root == null ? null : root.getJSONArray("result");
        if (result == null || result.isEmpty()) {
            return List.of();
        }
        List<VectorSearchHit> hits = new ArrayList<>(result.size());
        for (int i = 0; i < result.size(); i++) {
            JSONObject item = result.getJSONObject(i);
            if (item == null) {
                continue;
            }
            Long id = item.getLong("id");
            Double score = item.getDouble("score");
            if (id != null && id > 0 && score != null && score >= minCosine) {
                hits.add(new VectorSearchHit(id, score, VectorSearchHit.SOURCE_DENSE));
            }
        }
        hits.sort(Comparator.comparingDouble(VectorSearchHit::score).reversed());
        return hits;
    }

    @Override
    public void deleteByIds(String collectionName, List<Long> chunkIds) {
        requireCollectionName(collectionName);
        if (chunkIds == null || chunkIds.isEmpty()) {
            return;
        }
        List<Long> validIds = chunkIds.stream()
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();
        if (validIds.isEmpty()) {
            return;
        }
        for (int start = 0; start < validIds.size(); start += DELETE_CHUNK_SIZE) {
            int end = Math.min(start + DELETE_CHUNK_SIZE, validIds.size());
            List<Long> sub = validIds.subList(start, end);
            try {
                restClient.post()
                        .uri("/collections/{name}/points/delete?wait=true", collectionName)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(JSON.toJSONString(Map.of("points", sub)))
                        .retrieve()
                        .toBodilessEntity();
            } catch (HttpClientErrorException e) {
                if (isNotFound(e)) {
                    return;
                }
                throw e;
            }
        }
    }

    @Override
    public long countPoints(String collectionName) {
        requireCollectionName(collectionName);
        try {
            String raw = restClient.post()
                    .uri("/collections/{name}/points/count", collectionName)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(JSON.toJSONString(Map.of("exact", true)))
                    .retrieve()
                    .body(String.class);
            JSONObject root = raw == null ? null : JSON.parseObject(raw);
            JSONObject result = root == null ? null : root.getJSONObject("result");
            Long count = result == null ? null : result.getLong("count");
            return count == null ? 0L : count;
        } catch (HttpClientErrorException e) {
            if (isNotFound(e)) {
                return 0L;
            }
            throw e;
        }
    }

    @Override
    public void switchAlias(String aliasName, String targetCollection) {
        if (aliasName == null || aliasName.isBlank()) {
            throw new IllegalArgumentException("aliasName 不能为空");
        }
        requireCollectionName(targetCollection);
        List<Map<String, Object>> actions = new ArrayList<>(2);
        if (aliasExists(aliasName)) {
            actions.add(Map.of("delete_alias", Map.of("alias_name", aliasName)));
        }
        actions.add(Map.of("create_alias", Map.of(
                "collection_name", targetCollection,
                "alias_name", aliasName)));
        restClient.post()
                .uri("/collections/aliases")
                .contentType(MediaType.APPLICATION_JSON)
                .body(JSON.toJSONString(Map.of("actions", actions)))
                .retrieve()
                .toBodilessEntity();
        log.info("Qdrant 别名已原子切换 alias={} -> collection={}", aliasName, targetCollection);
    }

    /** 分页扫描集合内全部 point_id（仅用于定期对账检出孤儿点，不拉取向量与正文） */
    public Set<Long> scrollAllPointIds(String collectionName) {
        requireCollectionName(collectionName);
        Set<Long> ids = new LinkedHashSet<>();
        Object offset = null;
        while (true) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("limit", SCROLL_PAGE_SIZE);
            body.put("with_payload", false);
            body.put("with_vector", false);
            if (offset != null) {
                body.put("offset", offset);
            }
            String raw;
            try {
                raw = restClient.post()
                        .uri("/collections/{name}/points/scroll", collectionName)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(JSON.toJSONString(body))
                        .retrieve()
                        .body(String.class);
            } catch (HttpClientErrorException e) {
                if (isNotFound(e)) {
                    return ids;
                }
                throw e;
            }
            JSONObject root = raw == null ? null : JSON.parseObject(raw);
            JSONObject result = root == null ? null : root.getJSONObject("result");
            if (result == null) {
                break;
            }
            JSONArray points = result.getJSONArray("points");
            if (points != null) {
                for (int i = 0; i < points.size(); i++) {
                    JSONObject item = points.getJSONObject(i);
                    Long id = item == null ? null : item.getLong("id");
                    if (id != null && id > 0) {
                        ids.add(id);
                    }
                }
            }
            Object nextOffset = result.get("next_page_offset");
            if (nextOffset == null || points == null || points.isEmpty()) {
                break;
            }
            offset = nextOffset;
        }
        return ids;
    }

    private boolean collectionExists(String collectionName) {
        try {
            restClient.get()
                    .uri("/collections/{name}", collectionName)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (HttpClientErrorException e) {
            if (isNotFound(e)) {
                return false;
            }
            throw e;
        }
    }

    private boolean aliasExists(String aliasName) {
        try {
            String raw = restClient.get()
                    .uri("/aliases")
                    .retrieve()
                    .body(String.class);
            JSONObject root = raw == null ? null : JSON.parseObject(raw);
            JSONObject result = root == null ? null : root.getJSONObject("result");
            JSONArray aliases = result == null ? null : result.getJSONArray("aliases");
            if (aliases == null) {
                return false;
            }
            for (int i = 0; i < aliases.size(); i++) {
                JSONObject item = aliases.getJSONObject(i);
                if (item != null && aliasName.equals(item.getString("alias_name"))) {
                    return true;
                }
            }
            return false;
        } catch (HttpClientErrorException e) {
            if (isNotFound(e)) {
                return false;
            }
            throw e;
        }
    }

    private void ensurePayloadIndex(String collectionName, String fieldName, String fieldSchema) {
        Map<String, Object> body = Map.of(
                "field_name", fieldName,
                "field_schema", fieldSchema);
        restClient.put()
                .uri("/collections/{name}/index?wait=true", collectionName)
                .contentType(MediaType.APPLICATION_JSON)
                .body(JSON.toJSONString(body))
                .retrieve()
                .toBodilessEntity();
    }

    private static Map<String, Object> buildSearchFilter(Long userId, Long careerId) {
        List<Map<String, Object>> must = new ArrayList<>();
        must.add(matchCondition("status", "READY"));
        if (userId != null) {
            must.add(Map.of("should", List.of(
                    matchCondition("is_public", "1"),
                    matchCondition("owner_id", userId))));
        } else {
            must.add(matchCondition("is_public", "1"));
        }
        if (careerId != null) {
            must.add(Map.of("should", List.of(
                    matchCondition("career_id", careerId),
                    Map.of("is_null", Map.of("key", "career_id")))));
        }
        return Map.of("must", must);
    }

    private static Map<String, Object> matchCondition(String key, Object value) {
        return Map.of("key", key, "match", Map.of("value", value));
    }

    private static List<Float> toFloatList(float[] vector) {
        List<Float> list = new ArrayList<>(vector.length);
        for (float v : vector) {
            if (!Float.isFinite(v)) {
                throw new IllegalArgumentException("向量包含非法数值(NaN/Infinity)");
            }
            list.add(v);
        }
        return list;
    }

    private static boolean isNotFound(HttpClientErrorException e) {
        HttpStatusCode code = e.getStatusCode();
        return code != null && code.value() == 404;
    }

    private static void requireCollectionName(String collectionName) {
        if (collectionName == null || collectionName.isBlank()) {
            throw new IllegalArgumentException("collectionName 不能为空");
        }
    }

    private static String normalizeBaseUrl(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("Qdrant URL 不能为空");
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
