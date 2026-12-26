package com.ruoyi.knows.rag;

import java.util.List;
import java.util.Map;

/**
 * M2 混合检索统一结果契约：包含复核后的片段、引用、分阶段耗时、降级标记与越权拦截计数。
 */
public record RagRetrievalResult(
        List<Map<String, Object>> items,
        List<RagCitation> citations,
        String formattedContext,
        long retrieveMs,
        long rerankMs,
        boolean reranked,
        boolean degraded,
        String degradeReason,
        int visibilityFilteredCount
) {

    public RagRetrievalResult {
        items = items == null ? List.of() : List.copyOf(items);
        citations = citations == null ? List.of() : List.copyOf(citations);
        formattedContext = formattedContext == null ? "" : formattedContext;
        retrieveMs = Math.max(0L, retrieveMs);
        rerankMs = Math.max(0L, rerankMs);
        degradeReason = degradeReason == null ? "" : degradeReason;
        visibilityFilteredCount = Math.max(0, visibilityFilteredCount);
    }

    public static RagRetrievalResult empty() {
        return new RagRetrievalResult(List.of(), List.of(), "", 0L, 0L, false, false, "", 0);
    }
}
