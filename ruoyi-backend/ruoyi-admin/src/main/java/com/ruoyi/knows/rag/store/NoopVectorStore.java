package com.ruoyi.knows.rag.store;

import com.ruoyi.knows.rag.VectorPoint;
import com.ruoyi.knows.rag.VectorSearchHit;
import com.ruoyi.knows.rag.VectorStore;

import java.util.List;

/**
 * 空操作向量存储兜底实现：在 {@code knows.rag.qdrant.enabled=false} 时装配，
 * 保障本地无 Docker 开发与既有隔离测试零外部依赖启动。
 */
public class NoopVectorStore implements VectorStore {

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public void ensureCollection(String collectionName, int vectorDim) {
        // no-op
    }

    @Override
    public void upsertBatch(String collectionName, List<VectorPoint> points) {
        // no-op
    }

    @Override
    public List<VectorSearchHit> searchDense(String collectionName, float[] queryVector,
                                             Long userId, Long careerId, int limit, double minCosine) {
        return List.of();
    }

    @Override
    public void deleteByIds(String collectionName, List<Long> chunkIds) {
        // no-op
    }

    @Override
    public long countPoints(String collectionName) {
        return 0L;
    }

    @Override
    public void switchAlias(String aliasName, String targetCollection) {
        // no-op
    }
}
