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
 * 知识向量索引维护（方案A）
 * 依赖 spring-ai-alibaba 自动装配的 DashScopeEmbeddingModel（text-embedding-v3），与对话模型共用 DASHSCOPE_API_KEY。
 * 铁律：embedding 缺失或单行失败 → 吞异常仅告警，绝不阻断知识 CRUD；查询端对无向量行自动按关键词降级。
 *
 * @author 太馨元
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
     * 知识块入库/变更后同步建向量（覆盖式：先清旧再插，天然幂等，重复编辑安全）。
     *
     * @return true=向量成功入库；false=跳过（embedding 不可用 / 入参不合法 / embed 异常）
     */
    public boolean index(KnowsKnowledge k) {
        if (k == null || k.getKnowledgeId() == null) {
            return false;
        }
        if (!StringUtils.hasText(k.getContent())) {
            return false;
        }
        EmbeddingModel em = embeddingProvider.getIfAvailable();
        if (em == null) {
            if (embeddingMissingWarned.compareAndSet(false, true)) {
                log.warn("DashScopeEmbeddingModel 未装配（检查 spring.ai.dashscope.embedding 配置），知识向量索引停用，检索降级为纯关键词");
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
            log.warn("知识向量化失败 knowledgeId={}, err={}", k.getKnowledgeId(), e.getMessage());
            return false;
        }
    }

    /** 删除向量行（物理删；主表删除是逻辑删 del_flag，此处同步清理避免脏向量） */
    public void deleteByKnowledgeId(Long knowledgeId) {
        if (knowledgeId == null) {
            return;
        }
        vectorMapper.deleteById(knowledgeId);
    }

    /**
     * 存量回填 / 修复：遍历全部启用知识块行重建向量（MP 对逻辑删除列自动过滤）。
     *
     * @return 成功行数
     */
    public int reindexAllActive() {
        List<KnowsKnowledge> rows = knowledgeMapper.selectList(new LambdaQueryWrapper<KnowsKnowledge>()
                .eq(KnowsKnowledge::getStatus, "0"));
        int ok = 0;
        for (KnowsKnowledge k : rows) {
            if (index(k)) {
                ok++;
            }
        }
        log.info("知识向量重建完成 total={}, ok={}", rows.size(), ok);
        return ok;
    }
}
