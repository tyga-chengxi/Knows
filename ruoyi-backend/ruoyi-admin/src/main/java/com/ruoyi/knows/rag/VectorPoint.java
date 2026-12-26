package com.ruoyi.knows.rag;

import java.util.Map;

/**
 * 向量写入点契约（pointId 固定与 knows_knowledge_chunk.chunk_id 一致）。
 *
 * <p>payload 仅存放可见性预筛与版本对账元数据（doc_id/owner_id/is_public/career_id/status/embedding_version），
 * 不作为正文可信来源。</p>
 */
public record VectorPoint(
        Long chunkId,
        float[] vector,
        Map<String, Object> payload
) {

    public VectorPoint {
        if (chunkId == null || chunkId <= 0) {
            throw new IllegalArgumentException("chunkId 必须为正整数");
        }
        if (vector == null || vector.length == 0) {
            throw new IllegalArgumentException("向量不能为空");
        }
        vector = vector.clone();
        payload = payload == null ? Map.of() : Map.copyOf(payload);
    }
}
