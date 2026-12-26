package com.ruoyi.knows.rag.ingest;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ruoyi.knows.ai.gateway.AiEmbedRequest;
import com.ruoyi.knows.ai.gateway.AiEmbedResult;
import com.ruoyi.knows.ai.gateway.AiGateway;
import com.ruoyi.knows.ai.gateway.AiGatewayException;
import com.ruoyi.knows.config.KnowsRagConfig;
import com.ruoyi.knows.domain.KnowsKnowledgeChunk;
import com.ruoyi.knows.domain.KnowsKnowledgeDocument;
import com.ruoyi.knows.domain.KnowsRagCollectionState;
import com.ruoyi.knows.mapper.KnowsKnowledgeChunkMapper;
import com.ruoyi.knows.mapper.KnowsKnowledgeDocumentMapper;
import com.ruoyi.knows.queue.TaskContext;
import com.ruoyi.knows.queue.TaskHandler;
import com.ruoyi.knows.queue.TaskPermanentException;
import com.ruoyi.knows.queue.TaskRetryableException;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.rag.VectorPoint;
import com.ruoyi.knows.rag.VectorStore;
import com.ruoyi.knows.rag.store.RagCollectionManager;
import com.ruoyi.knows.service.rag.VectorCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * M2 全量版本化向量重建处理器（消费 {@link TaskTypes#RAG_REINDEX}）。
 *
 * <p>向新版本集合（如 {@code knows_chunks_v2}）按 {@code chunk_id} 游标分批重嵌并写入 Qdrant，
 * 支持崩溃后断点续跑；全部校验点数一致后原子切换 alias，保留旧集合作为回滚窗口。</p>
 */
@Component
public class RagReindexTaskHandler implements TaskHandler {

    private static final Logger log = LoggerFactory.getLogger(RagReindexTaskHandler.class);

    private final KnowsKnowledgeDocumentMapper documentMapper;
    private final KnowsKnowledgeChunkMapper chunkMapper;
    private final VectorStore vectorStore;
    private final RagCollectionManager collectionManager;
    private final KnowsRagConfig ragConfig;
    private final ObjectProvider<AiGateway> aiGatewayProvider;
    private final ObjectProvider<EmbeddingModel> embeddingModelProvider;

    public RagReindexTaskHandler(KnowsKnowledgeDocumentMapper documentMapper,
                                 KnowsKnowledgeChunkMapper chunkMapper,
                                 VectorStore vectorStore,
                                 RagCollectionManager collectionManager,
                                 KnowsRagConfig ragConfig,
                                 ObjectProvider<AiGateway> aiGatewayProvider,
                                 ObjectProvider<EmbeddingModel> embeddingModelProvider) {
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.vectorStore = vectorStore;
        this.collectionManager = collectionManager;
        this.ragConfig = ragConfig;
        this.aiGatewayProvider = aiGatewayProvider;
        this.embeddingModelProvider = embeddingModelProvider;
    }

    @Override
    public String taskType() {
        return TaskTypes.RAG_REINDEX;
    }

    @Override
    public void handle(TaskContext ctx) throws Exception {
        if (ctx == null) {
            throw new TaskPermanentException("RAG_REINDEX 任务上下文不能为空");
        }
        String targetCollection = resolveCollectionName(ctx);
        String embeddingVersion = ragConfig.resolvedEmbeddingVersion();
        String usedModel = ragConfig.resolvedEmbeddingModel();
        int batchSize = ragConfig.resolvedEmbedBatchSize();

        if (vectorStore.isEnabled()) {
            vectorStore.ensureCollection(targetCollection, ragConfig.resolvedVectorDim());
        }

        long afterChunkId = 0L;
        long processed = 0L;
        Set<Long> touchedDocIds = new LinkedHashSet<>();

        while (true) {
            if (ctx.isCancelled()) {
                log.info("RAG_REINDEX 任务被取消 targetCollection={} processed={}", targetCollection, processed);
                return;
            }
            List<KnowsKnowledgeChunk> batch = chunkMapper.selectReindexBatchAfterId(afterChunkId, batchSize);
            if (batch == null || batch.isEmpty()) {
                break;
            }
            afterChunkId = batch.get(batch.size() - 1).getChunkId();

            List<KnowsKnowledgeChunk> pending = new ArrayList<>();
            for (KnowsKnowledgeChunk chunk : batch) {
                touchedDocIds.add(chunk.getDocId());
                // 断点续跑：已写入目标新集合的切片跳过重复 embedding
                boolean alreadyInTarget = KnowsKnowledgeChunk.STATUS_READY.equals(chunk.getStatus())
                        && targetCollection.equals(chunk.getQdrantCollection());
                if (!alreadyInTarget) {
                    pending.add(chunk);
                }
            }
            if (pending.isEmpty()) {
                processed += batch.size();
                continue;
            }

            Map<Long, KnowsKnowledgeDocument> docMap = loadDocs(pending);
            List<KnowsKnowledgeChunk> validChunks = new ArrayList<>(pending.size());
            List<String> texts = new ArrayList<>(pending.size());
            for (KnowsKnowledgeChunk chunk : pending) {
                if (docMap.containsKey(chunk.getDocId()) && StrUtil.isNotBlank(chunk.getContent())) {
                    validChunks.add(chunk);
                    texts.add(VectorCodec.truncate(chunk.getContent()));
                }
            }
            if (validChunks.isEmpty()) {
                continue;
            }

            EmbedResult embedded = embedBatch(texts, ctx.userId(), ctx.taskId(), ctx.traceId());
            if (StrUtil.isNotBlank(embedded.model())) {
                usedModel = embedded.model();
            }
            if (vectorStore.isEnabled()) {
                List<VectorPoint> points = new ArrayList<>(validChunks.size());
                for (int i = 0; i < validChunks.size(); i++) {
                    KnowsKnowledgeChunk chunk = validChunks.get(i);
                    KnowsKnowledgeDocument doc = docMap.get(chunk.getDocId());
                    points.add(new VectorPoint(chunk.getChunkId(), embedded.vectors().get(i),
                            RagIngestTaskHandler.buildPayload(doc, chunk, embeddingVersion)));
                }
                try {
                    vectorStore.upsertBatch(targetCollection, points);
                } catch (RuntimeException e) {
                    throw new TaskRetryableException("重建批量写入 Qdrant 失败: " + e.getMessage(), e);
                }
            }

            List<Long> chunkIds = validChunks.stream().map(KnowsKnowledgeChunk::getChunkId).toList();
            chunkMapper.update(null, new LambdaUpdateWrapper<KnowsKnowledgeChunk>()
                    .in(KnowsKnowledgeChunk::getChunkId, chunkIds)
                    .set(KnowsKnowledgeChunk::getStatus, KnowsKnowledgeChunk.STATUS_READY)
                    .set(KnowsKnowledgeChunk::getEmbeddingModel, usedModel)
                    .set(KnowsKnowledgeChunk::getEmbeddingVersion, embeddingVersion)
                    .set(KnowsKnowledgeChunk::getQdrantCollection, targetCollection)
                    .set(KnowsKnowledgeChunk::getUpdateTime, new Date()));
            processed += validChunks.size();
        }

        // 将随重建完成切片的存量 UPLOADED/PROCESSING 文档统一置 READY
        if (!touchedDocIds.isEmpty()) {
            documentMapper.update(null, new LambdaUpdateWrapper<KnowsKnowledgeDocument>()
                    .in(KnowsKnowledgeDocument::getDocId, touchedDocIds)
                    .in(KnowsKnowledgeDocument::getStatus,
                            List.of(KnowsKnowledgeDocument.STATUS_UPLOADED, KnowsKnowledgeDocument.STATUS_PROCESSING))
                    .set(KnowsKnowledgeDocument::getStatus, KnowsKnowledgeDocument.STATUS_READY)
                    .set(KnowsKnowledgeDocument::getEmbeddingModel, usedModel)
                    .set(KnowsKnowledgeDocument::getEmbeddingVersion, embeddingVersion)
                    .set(KnowsKnowledgeDocument::getUpdateTime, new Date()));
        }

        long expectedCount = chunkMapper.countReadyChunks();
        long finalPointCount = expectedCount;
        if (vectorStore.isEnabled()) {
            long actualCount = vectorStore.countPoints(targetCollection);
            if (actualCount < expectedCount) {
                throw new TaskRetryableException(String.format(
                        "重建集合点数校验未通过 collection=%s actual=%d expected=%d",
                        targetCollection, actualCount, expectedCount));
            }
            finalPointCount = actualCount;
        }
        collectionManager.activate(targetCollection, finalPointCount);
        log.info("RAG 全量版本化重建完成 collection={} processed={} pointCount={}",
                targetCollection, processed, finalPointCount);
    }

    private String resolveCollectionName(TaskContext ctx) {
        if (StrUtil.isNotBlank(ctx.payload())) {
            try {
                JSONObject obj = JSON.parseObject(ctx.payload());
                String fromPayload = obj == null ? null : obj.getString(TaskTypes.PAYLOAD_COLLECTION);
                if (StrUtil.isNotBlank(fromPayload)) {
                    return fromPayload.trim();
                }
            } catch (Exception ignored) {
                // fallback below
            }
        }
        if (StrUtil.isNotBlank(ctx.bizId())) {
            return ctx.bizId().trim();
        }
        KnowsRagCollectionState next = collectionManager.prepareNextCollection(
                ragConfig.resolvedEmbeddingModel(), ragConfig.resolvedVectorDim());
        return next.getCollectionName();
    }

    private Map<Long, KnowsKnowledgeDocument> loadDocs(List<KnowsKnowledgeChunk> chunks) {
        Set<Long> docIds = new LinkedHashSet<>();
        for (KnowsKnowledgeChunk c : chunks) {
            if (c.getDocId() != null) {
                docIds.add(c.getDocId());
            }
        }
        Map<Long, KnowsKnowledgeDocument> map = new HashMap<>();
        if (docIds.isEmpty()) {
            return map;
        }
        for (KnowsKnowledgeDocument doc : documentMapper.selectBatchIds(docIds)) {
            if (doc != null && !KnowsKnowledgeDocument.STATUS_DELETED.equals(doc.getStatus())) {
                map.put(doc.getDocId(), doc);
            }
        }
        return map;
    }

    private EmbedResult embedBatch(List<String> texts, Long userId, Long taskId, String traceId) {
        AiGateway gateway = aiGatewayProvider.getIfAvailable();
        if (gateway != null) {
            try {
                AiEmbedResult res = gateway.embed(AiEmbedRequest.batch(texts, userId, taskId, traceId));
                if (res == null || res.vectors().size() != texts.size()) {
                    throw new TaskRetryableException("AiGateway.embed 返回向量数量不匹配");
                }
                List<float[]> normalized = new ArrayList<>(texts.size());
                for (float[] v : res.vectors()) {
                    normalized.add(VectorCodec.normalize(v));
                }
                return new EmbedResult(normalized, res.model());
            } catch (AiGatewayException e) {
                if (!e.isRetryable()) {
                    throw new TaskPermanentException(e.getMessage(), e);
                }
                throw new TaskRetryableException("重建向量化失败: " + e.getMessage(), e);
            }
        }
        EmbeddingModel fallback = embeddingModelProvider.getIfAvailable();
        if (fallback == null) {
            if (!vectorStore.isEnabled()) {
                return new EmbedResult(List.of(), ragConfig.resolvedEmbeddingModel());
            }
            throw new TaskRetryableException("AiGateway 与 EmbeddingModel 均未装配");
        }
        try {
            List<float[]> raw = fallback.embed(texts);
            List<float[]> normalized = new ArrayList<>(raw.size());
            for (float[] v : raw) {
                normalized.add(VectorCodec.normalize(v));
            }
            return new EmbedResult(normalized, ragConfig.resolvedEmbeddingModel());
        } catch (RuntimeException e) {
            throw new TaskRetryableException("EmbeddingModel 重建向量化失败: " + e.getMessage(), e);
        }
    }

    private record EmbedResult(List<float[]> vectors, String model) {
    }
}
