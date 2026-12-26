package com.ruoyi.knows.rag;

import java.util.List;

/**
 * M2 向量存储抽象端口（默认由 Qdrant HTTP 适配器实现，本地关闭 Qdrant 时由 Noop 实现兜底）。
 *
 * <p>Qdrant payload 过滤只用于缩小候选集；所有召回结果注入 Prompt 前必须回 MySQL
 * 复核文档状态、公开/本人归属与标签位掩码（fail-closed）。</p>
 */
public interface VectorStore {

    /** 是否已启用外部向量库 */
    boolean isEnabled();

    /** 幂等确保集合存在（Cosine 距离 + 可见性 payload 索引） */
    void ensureCollection(String collectionName, int vectorDim);

    /** 批量写入或覆盖向量点（point_id = chunk_id） */
    void upsertBatch(String collectionName, List<VectorPoint> points);

    /** Dense 检索（返回真实余弦相似度 [-1, 1]，按分数降序） */
    List<VectorSearchHit> searchDense(String collectionName, float[] queryVector,
                                      Long userId, Long careerId, int limit, double minCosine);

    /** 按 chunkId 列表幂等删除向量点 */
    void deleteByIds(String collectionName, List<Long> chunkIds);

    /** 统计集合当前点数（用于定时对账） */
    long countPoints(String collectionName);

    /** 原子切换集合别名指向新版本集合 */
    void switchAlias(String aliasName, String targetCollection);
}
