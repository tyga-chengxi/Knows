package com.ruoyi.knows.service.rag;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.domain.KnowsKnowledgeVector;
import com.ruoyi.knows.mapper.KnowsKnowledgeMapper;
import com.ruoyi.knows.mapper.KnowsKnowledgeVectorMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 知识向量索引维护兼容壳（M2 保留旧 MySQL 向量表回退能力）。
 *
 * <p>M2 开启 {@code knows.rag.async-ingest-enabled=true} 后，上传/CRUD/全量重建均走
 * {@link com.ruoyi.knows.rag.ingest.KnowledgeIngestCoordinator} 与 Qdrant 异步流水线；
 * 本类仅在关闭异步入库开关或历史兼容路径下生效，embedding 缺失/异常吞错不阻断 CRUD。</p>
 */
@Component
public class KnowledgeVectorIndexer {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeVectorIndexer.class);

    private final ObjectProvider<EmbeddingModel> embeddingProvider;
    private final KnowsKnowledgeMapper knowledgeMapper;
    private final KnowsKnowledgeVectorMapper vectorMapper;

    /** embedding bean 缺失只告警一次，避免逐行刷屏 */
    private final AtomicBoolean embeddingMissingWarned = new AtomicBoolean(false);

    public KnowledgeVectorIndexer(ObjectProvider<EmbeddingModel> embeddingProvider,
                                  KnowsKnowledgeMapper knowledgeMapper,
                                  KnowsKnowledgeVectorMapper vectorMapper) {
        this.embeddingProvider = embeddingProvider;
        this.knowledgeMapper = knowledgeMapper;
        this.vectorMapper = vectorMapper;
    }

    public boolean embeddingAvailable() {
        return embeddingProvider.getIfAvailable() != null;
    }

    /**
     * 知识块入库/变更后同步建向量（旧兼容模式，覆盖式幂等）。
     *
     * @return true=向量成功入库；false=跳过（embedding 不可用 / 入参不合法 / embed 异常）
     */
    public boolean index(KnowsKnowledge k) {
        if (k == null || k.getKnowledgeId() == null || !StringUtils.hasText(k.getContent())) {
            return false;
        }
        EmbeddingModel em = embeddingProvider.getIfAvailable();
        if (em == null) {
            if (embeddingMissingWarned.compareAndSet(false, true)) {
                log.warn("DashScopeEmbeddingModel 未装配，旧知识向量索引停用");
            }
            return false;
        }
        try {
            float[] vector = VectorCodec.normalize(em.embed(VectorCodec.truncate(k.getContent())));
            if (vector == null || vector.length == 0) {
                return false;
            }
            vectorMapper.deleteById(k.getKnowledgeId());
            KnowsKnowledgeVector row = new KnowsKnowledgeVector();
            row.setKnowledgeId(k.getKnowledgeId());
            row.setEmbedding(VectorCodec.toBytes(vector));
            Date now = new Date();
            row.setCreateTime(now);
            row.setUpdateTime(now);
            vectorMapper.insert(row);
            return true;
        } catch (Exception e) {
            log.warn("旧知识向量化失败 knowledgeId={}, err={}", k.getKnowledgeId(), e.getMessage());
            return false;
        }
    }

    /** 删除旧向量表行（幂等清理避免脏向量） */
    public void deleteByKnowledgeId(Long knowledgeId) {
        if (knowledgeId == null) {
            return;
        }
        vectorMapper.deleteById(knowledgeId);
    }

    /** 存量旧向量表同步回填（仅在关闭异步入库开关时由旧路径触发） */
    public int reindexAllActive() {
        List<KnowsKnowledge> rows = knowledgeMapper.selectList(new LambdaQueryWrapper<KnowsKnowledge>()
                .eq(KnowsKnowledge::getStatus, "0"));
        int ok = 0;
        for (KnowsKnowledge k : rows) {
            if (index(k)) {
                ok++;
            }
        }
        log.info("旧知识向量表重建完成 total={}, ok={}", rows.size(), ok);
        return ok;
    }
}
