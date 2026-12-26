package com.ruoyi.knows.rag.ingest;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ruoyi.knows.ai.gateway.AiEmbedRequest;
import com.ruoyi.knows.ai.gateway.AiEmbedResult;
import com.ruoyi.knows.ai.gateway.AiGateway;
import com.ruoyi.knows.ai.gateway.AiGatewayException;
import com.ruoyi.knows.config.KnowsRagConfig;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.domain.KnowsKnowledgeChunk;
import com.ruoyi.knows.domain.KnowsKnowledgeDocument;
import com.ruoyi.knows.mapper.KnowsKnowledgeChunkMapper;
import com.ruoyi.knows.mapper.KnowsKnowledgeDocumentMapper;
import com.ruoyi.knows.mapper.KnowsKnowledgeMapper;
import com.ruoyi.knows.queue.TaskContext;
import com.ruoyi.knows.queue.TaskHandler;
import com.ruoyi.knows.queue.TaskPermanentException;
import com.ruoyi.knows.queue.TaskRetryableException;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.rag.VectorPoint;
import com.ruoyi.knows.rag.VectorStore;
import com.ruoyi.knows.rag.store.RagCollectionManager;
import com.ruoyi.knows.service.rag.VectorCodec;
import com.ruoyi.knows.storage.ObjectStorage;
import com.ruoyi.knows.storage.StorageBuckets;
import com.ruoyi.knows.storage.StoredObjectStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * M2 知识库异步解析、切片与向量入库处理器（消费 {@link TaskTypes#RAG_INGEST}）。
 *
 * <p>严格不依赖 {@code SecurityUtils}/ThreadLocal；按 16~32 批调 {@link AiGateway#embed}
 * 并写入 Qdrant，全部成功后在同一事务内将切片与文档原子置为 {@code READY}，
 * 中途失败绝不半可见且支持按 {@code content_hash} 断点续跑。</p>
 */
@Component
public class RagIngestTaskHandler implements TaskHandler {

    private static final Logger log = LoggerFactory.getLogger(RagIngestTaskHandler.class);
    private static final int PDF_MIN_TEXT_LENGTH = 30;
    private static final int ERROR_MSG_MAX_LEN = 500;
    private static final String LEGACY_REMARK_PREFIX = "legacy_knowledge_id:";

    private final KnowsKnowledgeDocumentMapper documentMapper;
    private final KnowsKnowledgeChunkMapper chunkMapper;
    private final KnowsKnowledgeMapper knowledgeMapper;
    private final ObjectStorage objectStorage;
    private final VectorStore vectorStore;
    private final RagCollectionManager collectionManager;
    private final KnowsRagConfig ragConfig;
    private final ObjectProvider<AiGateway> aiGatewayProvider;
    private final ObjectProvider<EmbeddingModel> embeddingModelProvider;
    private final TransactionTemplate transactionTemplate;

    public RagIngestTaskHandler(KnowsKnowledgeDocumentMapper documentMapper,
                                KnowsKnowledgeChunkMapper chunkMapper,
                                KnowsKnowledgeMapper knowledgeMapper,
                                ObjectStorage objectStorage,
                                VectorStore vectorStore,
                                RagCollectionManager collectionManager,
                                KnowsRagConfig ragConfig,
                                ObjectProvider<AiGateway> aiGatewayProvider,
                                ObjectProvider<EmbeddingModel> embeddingModelProvider,
                                PlatformTransactionManager transactionManager) {
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.knowledgeMapper = knowledgeMapper;
        this.objectStorage = objectStorage;
        this.vectorStore = vectorStore;
        this.collectionManager = collectionManager;
        this.ragConfig = ragConfig;
        this.aiGatewayProvider = aiGatewayProvider;
        this.embeddingModelProvider = embeddingModelProvider;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Override
    public String taskType() {
        return TaskTypes.RAG_INGEST;
    }

    @Override
    public void handle(TaskContext ctx) throws Exception {
        if (ctx == null) {
            throw new TaskPermanentException("RAG_INGEST 任务上下文不能为空");
        }
        if (ctx.isCancelled()) {
            return;
        }
        JSONObject payload = parsePayload(ctx.payload());
        Long docId = resolveDocId(ctx, payload);
        if (docId == null || docId <= 0) {
            throw new TaskPermanentException("RAG_INGEST 缺少有效 docId");
        }
        KnowsKnowledgeDocument doc = documentMapper.selectById(docId);
        if (doc == null || KnowsKnowledgeDocument.STATUS_DELETED.equals(doc.getStatus())) {
            return; // 文档已删除，幂等跳过
        }
        Integer payloadVersion = payload.getInteger("version");
        if (payloadVersion != null && doc.getVersion() != null && payloadVersion < doc.getVersion()) {
            log.info("忽略过期入库任务 docId={} payloadVersion={} currentVersion={}",
                    docId, payloadVersion, doc.getVersion());
            return;
        }
        Long legacyKnowledgeId = payload.getLong("legacyKnowledgeId");
        if (legacyKnowledgeId == null) {
            legacyKnowledgeId = extractLegacyId(doc.getRemark());
        }

        // ① 拉取原文并按标题+重叠切块
        String rawText = loadDocumentText(doc, legacyKnowledgeId);
        if (rawText == null || rawText.isBlank()) {
            throw new TaskPermanentException("知识文档正文为空，无法入库 docId=" + docId);
        }
        final List<RagChunkSplitter.ChunkPiece> pieces;
        try {
            pieces = RagChunkSplitter.split(doc.getTitle(), rawText,
                    ragConfig.resolvedChunkMaxChars(), ragConfig.resolvedChunkOverlapChars());
        } catch (IllegalArgumentException e) {
            throw new TaskPermanentException("知识文档切块失败: " + e.getMessage(), e);
        }

        // ② 幂等准备切片行（同哈希序列复用 chunkId 支撑断点续跑；版本变更先落新切片再清旧点）
        ChunkPrepareResult prepared = prepareChunks(doc, pieces, legacyKnowledgeId);
        List<KnowsKnowledgeChunk> chunks = prepared.currentChunks();

        // ③ 批量向量化 + Qdrant upsert（分批 16~32，已完成批次断点跳过）
        String targetCollection = collectionManager.ensureActiveCollectionReady();
        String embeddingVersion = ragConfig.resolvedEmbeddingVersion();
        String usedModel = ragConfig.resolvedEmbeddingModel();
        int batchSize = ragConfig.resolvedEmbedBatchSize();

        boolean forceReembed = Boolean.TRUE.equals(payload.getBoolean("forceReembed"));
        List<KnowsKnowledgeChunk> toEmbed = new ArrayList<>();
        for (KnowsKnowledgeChunk chunk : chunks) {
            boolean alreadyEmbedded = !forceReembed
                    && (KnowsKnowledgeChunk.STATUS_EMBEDDED.equals(chunk.getStatus())
                    || KnowsKnowledgeChunk.STATUS_READY.equals(chunk.getStatus()))
                    && targetCollection.equals(chunk.getQdrantCollection())
                    && embeddingVersion.equals(chunk.getEmbeddingVersion());
            if (!alreadyEmbedded) {
                toEmbed.add(chunk);
            }
        }

        for (int start = 0; start < toEmbed.size(); start += batchSize) {
            if (ctx.isCancelled()) {
                return;
            }
            int end = Math.min(start + batchSize, toEmbed.size());
            List<KnowsKnowledgeChunk> batch = toEmbed.subList(start, end);
            List<String> texts = new ArrayList<>(batch.size());
            for (KnowsKnowledgeChunk chunk : batch) {
                texts.add(VectorCodec.truncate(chunk.getContent()));
            }
            EmbedBatchOutput embedded = embedBatch(texts, doc.getOwnerId(), ctx.taskId(), ctx.traceId());
            if (StrUtil.isNotBlank(embedded.model())) {
                usedModel = embedded.model();
            }
            if (vectorStore.isEnabled()) {
                List<VectorPoint> points = new ArrayList<>(batch.size());
                for (int i = 0; i < batch.size(); i++) {
                    KnowsKnowledgeChunk chunk = batch.get(i);
                    points.add(new VectorPoint(chunk.getChunkId(), embedded.vectors().get(i),
                            buildPayload(doc, chunk, embeddingVersion)));
                }
                try {
                    vectorStore.upsertBatch(targetCollection, points);
                } catch (RuntimeException e) {
                    throw new TaskRetryableException("Qdrant 批量写入失败: " + e.getMessage(), e);
                }
            }
            markBatchEmbedded(batch, usedModel, embeddingVersion, targetCollection);
        }

        // ④ 终态事务原子置 READY（中途若已被删或版本更新则回滚新写入点）
        final String finalModel = usedModel;
        final List<Long> currentIds = chunks.stream().map(KnowsKnowledgeChunk::getChunkId).toList();
        Boolean committed = transactionTemplate.execute(status -> {
            KnowsKnowledgeDocument latest = documentMapper.selectById(docId);
            if (latest == null || KnowsKnowledgeDocument.STATUS_DELETED.equals(latest.getStatus())) {
                return Boolean.FALSE;
            }
            if (payloadVersion != null && latest.getVersion() != null && payloadVersion < latest.getVersion()) {
                return Boolean.FALSE;
            }
            chunkMapper.markChunksReady(docId, currentIds, finalModel, embeddingVersion, targetCollection);
            documentMapper.update(null, new LambdaUpdateWrapper<KnowsKnowledgeDocument>()
                    .eq(KnowsKnowledgeDocument::getDocId, docId)
                    .set(KnowsKnowledgeDocument::getStatus, KnowsKnowledgeDocument.STATUS_READY)
                    .set(KnowsKnowledgeDocument::getChunkCount, currentIds.size())
                    .set(KnowsKnowledgeDocument::getEmbeddingModel, finalModel)
                    .set(KnowsKnowledgeDocument::getEmbeddingVersion, embeddingVersion)
                    .set(KnowsKnowledgeDocument::getErrorCode, null)
                    .set(KnowsKnowledgeDocument::getErrorMsg, null)
                    .set(KnowsKnowledgeDocument::getUpdateTime, new Date()));
            return Boolean.TRUE;
        });

        if (!Boolean.TRUE.equals(committed)) {
            if (vectorStore.isEnabled()) {
                try {
                    vectorStore.deleteByIds(targetCollection, currentIds);
                } catch (RuntimeException e) {
                    log.warn("取消并发冲突入库点清理失败 docId={}: {}", docId, e.getMessage());
                }
            }
            return;
        }
        // ⑤ 清理被新版本取代的旧切片 Qdrant 点（best-effort，失败由对账兜底）
        if (vectorStore.isEnabled() && !prepared.obsoleteChunkIds().isEmpty()) {
            try {
                vectorStore.deleteByIds(targetCollection, prepared.obsoleteChunkIds());
            } catch (RuntimeException e) {
                log.warn("旧版本切片点清理失败 docId={}: {}", docId, e.getMessage());
            }
        }
        log.info("RAG 文档入库完成 docId={} chunks={} collection={} model={}",
                docId, currentIds.size(), targetCollection, finalModel);
    }

    @Override
    public void onTerminalFailure(TaskContext ctx, Throwable error) {
        JSONObject payload = parsePayload(ctx == null ? null : ctx.payload());
        Long docId = resolveDocId(ctx, payload);
        if (docId == null) {
            return;
        }
        String code = (error instanceof AiGatewayException age)
                ? age.getErrorCode()
                : (error instanceof TaskPermanentException ? "RAG_INGEST_PERMANENT" : "RAG_INGEST_FAILED");
        String msg = error == null || error.getMessage() == null ? "知识入库失败" : error.getMessage();
        if (msg.length() > ERROR_MSG_MAX_LEN) {
            msg = msg.substring(0, ERROR_MSG_MAX_LEN);
        }
        try {
            String finalMsg = msg;
            transactionTemplate.executeWithoutResult(status -> {
                documentMapper.update(null, new LambdaUpdateWrapper<KnowsKnowledgeDocument>()
                        .eq(KnowsKnowledgeDocument::getDocId, docId)
                        .ne(KnowsKnowledgeDocument::getStatus, KnowsKnowledgeDocument.STATUS_DELETED)
                        .ne(KnowsKnowledgeDocument::getStatus, KnowsKnowledgeDocument.STATUS_READY)
                        .set(KnowsKnowledgeDocument::getStatus, KnowsKnowledgeDocument.STATUS_FAILED)
                        .set(KnowsKnowledgeDocument::getErrorCode, code)
                        .set(KnowsKnowledgeDocument::getErrorMsg, finalMsg)
                        .set(KnowsKnowledgeDocument::getUpdateTime, new Date()));
                chunkMapper.update(null, new LambdaUpdateWrapper<KnowsKnowledgeChunk>()
                        .eq(KnowsKnowledgeChunk::getDocId, docId)
                        .ne(KnowsKnowledgeChunk::getStatus, KnowsKnowledgeChunk.STATUS_READY)
                        .ne(KnowsKnowledgeChunk::getStatus, KnowsKnowledgeChunk.STATUS_DELETED)
                        .set(KnowsKnowledgeChunk::getStatus, KnowsKnowledgeChunk.STATUS_FAILED)
                        .set(KnowsKnowledgeChunk::getUpdateTime, new Date()));
            });
        } catch (Exception e) {
            log.warn("回写知识文档失败状态异常 docId={}: {}", docId, e.getMessage());
        }
    }

    private ChunkPrepareResult prepareChunks(KnowsKnowledgeDocument doc,
                                             List<RagChunkSplitter.ChunkPiece> pieces,
                                             Long legacyKnowledgeId) {
        return transactionTemplate.execute(status -> {
            List<KnowsKnowledgeChunk> existing = chunkMapper.selectList(
                    new LambdaQueryWrapper<KnowsKnowledgeChunk>()
                            .eq(KnowsKnowledgeChunk::getDocId, doc.getDocId())
                            .orderByAsc(KnowsKnowledgeChunk::getChunkIndex, KnowsKnowledgeChunk::getChunkId));
            if (matchesPieces(existing, pieces)) {
                return new ChunkPrepareResult(existing, List.of());
            }
            List<Long> obsoleteIds = existing.stream().map(KnowsKnowledgeChunk::getChunkId).toList();
            if (!obsoleteIds.isEmpty()) {
                chunkMapper.markChunksDeletedByDocId(doc.getDocId());
            }
            List<KnowsKnowledgeChunk> created = new ArrayList<>(pieces.size());
            for (int i = 0; i < pieces.size(); i++) {
                RagChunkSplitter.ChunkPiece piece = pieces.get(i);
                KnowsKnowledgeChunk row = new KnowsKnowledgeChunk();
                row.setDocId(doc.getDocId());
                if (i == 0 && legacyKnowledgeId != null) {
                    row.setLegacyKnowledgeId(legacyKnowledgeId);
                }
                row.setChunkIndex(piece.chunkIndex());
                row.setTitle(piece.title());
                row.setContent(piece.content());
                row.setCharCount(piece.charCount());
                row.setTokenCount(piece.tokenCount());
                row.setContentHash(piece.contentHash());
                row.setStatus(KnowsKnowledgeChunk.STATUS_PENDING);
                chunkMapper.insert(row);
                created.add(row);
            }
            return new ChunkPrepareResult(created, obsoleteIds);
        });
    }

    private static boolean matchesPieces(List<KnowsKnowledgeChunk> existing, List<RagChunkSplitter.ChunkPiece> pieces) {
        if (existing == null || existing.size() != pieces.size()) {
            return false;
        }
        for (int i = 0; i < pieces.size(); i++) {
            KnowsKnowledgeChunk row = existing.get(i);
            RagChunkSplitter.ChunkPiece piece = pieces.get(i);
            if (!piece.contentHash().equals(row.getContentHash())
                    || !Integer.valueOf(piece.chunkIndex()).equals(row.getChunkIndex())) {
                return false;
            }
        }
        return true;
    }

    private void markBatchEmbedded(List<KnowsKnowledgeChunk> batch, String model, String version, String collection) {
        Date now = new Date();
        List<Long> ids = batch.stream().map(KnowsKnowledgeChunk::getChunkId).toList();
        chunkMapper.update(null, new LambdaUpdateWrapper<KnowsKnowledgeChunk>()
                .in(KnowsKnowledgeChunk::getChunkId, ids)
                .set(KnowsKnowledgeChunk::getStatus, KnowsKnowledgeChunk.STATUS_EMBEDDED)
                .set(KnowsKnowledgeChunk::getEmbeddingModel, model)
                .set(KnowsKnowledgeChunk::getEmbeddingVersion, version)
                .set(KnowsKnowledgeChunk::getQdrantCollection, collection)
                .set(KnowsKnowledgeChunk::getUpdateTime, now));
    }

    private String loadDocumentText(KnowsKnowledgeDocument doc, Long legacyKnowledgeId) throws Exception {
        if (StrUtil.isNotBlank(doc.getSourceObjectKey())) {
            String bucket = StrUtil.blankToDefault(doc.getSourceBucket(), StorageBuckets.KNOWLEDGE_SRC);
            byte[] bytes;
            try (StoredObjectStream stream = objectStorage.open(bucket, doc.getSourceObjectKey())) {
                bytes = stream.stream().readAllBytes();
            } catch (RuntimeException e) {
                throw new TaskRetryableException("读取知识原文对象失败: " + e.getMessage(), e);
            }
            return extractTextFromBytes(bytes, doc.getSourceFileType());
        }
        if (legacyKnowledgeId != null) {
            KnowsKnowledge legacy = knowledgeMapper.selectById(legacyKnowledgeId);
            if (legacy != null && StrUtil.isNotBlank(legacy.getContent())) {
                return legacy.getContent();
            }
        }
        List<KnowsKnowledgeChunk> existing = chunkMapper.selectList(
                new LambdaQueryWrapper<KnowsKnowledgeChunk>()
                        .eq(KnowsKnowledgeChunk::getDocId, doc.getDocId())
                        .orderByAsc(KnowsKnowledgeChunk::getChunkIndex));
        if (!existing.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (KnowsKnowledgeChunk c : existing) {
                if (StrUtil.isNotBlank(c.getContent())) {
                    if (!sb.isEmpty()) {
                        sb.append("\n\n");
                    }
                    sb.append(c.getContent());
                }
            }
            return sb.toString();
        }
        return "";
    }

    private String extractTextFromBytes(byte[] bytes, String fileType) throws Exception {
        if (bytes == null || bytes.length == 0) {
            throw new TaskPermanentException("知识原文内容为空");
        }
        String ext = fileType == null ? "txt" : fileType.trim().toLowerCase(Locale.ROOT);
        try {
            return switch (ext) {
                // md 保留标题层级，交 RagChunkSplitter 按标题切块
                case "txt", "md", "" -> new String(bytes, StandardCharsets.UTF_8);
                case "pdf" -> extractPdf(bytes);
                case "docx" -> extractDocx(bytes);
                default -> throw new TaskPermanentException("不支持的知识原文格式: " + ext);
            };
        } catch (TaskPermanentException e) {
            throw e;
        } catch (Exception e) {
            throw new TaskPermanentException("知识原文解析失败(" + ext + "): " + e.getMessage(), e);
        }
    }

    private static String extractPdf(byte[] bytes) throws Exception {
        try (var document = Loader.loadPDF(bytes);
             var writer = new StringWriter()) {
            var stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.writeText(document, writer);
            String text = writer.toString().trim();
            if (text.length() < PDF_MIN_TEXT_LENGTH) {
                throw new TaskPermanentException("PDF 未提取到有效文字（可能是扫描件）");
            }
            return text;
        }
    }

    private static String extractDocx(byte[] bytes) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes));
             XWPFWordExtractor extractor = new XWPFWordExtractor(doc)) {
            String text = extractor.getText();
            return text == null ? "" : text.trim();
        }
    }

    private EmbedBatchOutput embedBatch(List<String> texts, Long userId, Long taskId, String traceId) {
        AiGateway gateway = aiGatewayProvider.getIfAvailable();
        if (gateway != null) {
            try {
                AiEmbedResult res = gateway.embed(AiEmbedRequest.batch(texts, userId, taskId, traceId));
                if (res == null || res.vectors().size() != texts.size()) {
                    throw new TaskRetryableException("AiGateway.embed 返回向量数量与输入不一致");
                }
                List<float[]> normalized = new ArrayList<>(texts.size());
                for (float[] v : res.vectors()) {
                    float[] norm = VectorCodec.normalize(v);
                    if (norm == null || norm.length == 0) {
                        throw new TaskRetryableException("AiGateway.embed 返回空向量");
                    }
                    normalized.add(norm);
                }
                return new EmbedBatchOutput(normalized, res.model());
            } catch (AiGatewayException e) {
                if (!e.isRetryable()) {
                    throw new TaskPermanentException(e.getMessage(), e);
                }
                throw new TaskRetryableException("批量向量化失败: " + e.getMessage(), e);
            } catch (TaskRetryableException | TaskPermanentException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new TaskRetryableException("批量向量化异常: " + e.getMessage(), e);
            }
        }
        // 编译/测试独立兜底：当切片 G1 的 AiGateway Bean 尚未装配时回落到 SpringAI EmbeddingModel
        EmbeddingModel fallback = embeddingModelProvider.getIfAvailable();
        if (fallback == null) {
            if (!vectorStore.isEnabled()) {
                return new EmbedBatchOutput(List.of(), ragConfig.resolvedEmbeddingModel());
            }
            throw new TaskRetryableException("AiGateway 与 EmbeddingModel 均未装配，无法执行向量化");
        }
        try {
            List<float[]> raw = fallback.embed(texts);
            if (raw == null || raw.size() != texts.size()) {
                throw new TaskRetryableException("EmbeddingModel 返回向量数量不匹配");
            }
            List<float[]> normalized = new ArrayList<>(raw.size());
            for (float[] v : raw) {
                normalized.add(VectorCodec.normalize(v));
            }
            return new EmbedBatchOutput(normalized, ragConfig.resolvedEmbeddingModel());
        } catch (RuntimeException e) {
            throw new TaskRetryableException("EmbeddingModel 向量化失败: " + e.getMessage(), e);
        }
    }

    static Map<String, Object> buildPayload(KnowsKnowledgeDocument doc,
                                            KnowsKnowledgeChunk chunk,
                                            String embeddingVersion) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("chunk_id", chunk.getChunkId());
        map.put("doc_id", doc.getDocId());
        map.put("owner_id", doc.getOwnerId() == null ? 0L : doc.getOwnerId());
        map.put("is_public", "1".equals(doc.getIsPublic()) ? "1" : "0");
        if (doc.getCareerId() != null) {
            map.put("career_id", doc.getCareerId());
        }
        map.put("status", KnowsKnowledgeChunk.STATUS_READY);
        map.put("embedding_version", embeddingVersion);
        map.put("content_hash", chunk.getContentHash() == null ? "" : chunk.getContentHash());
        return map;
    }

    private static JSONObject parsePayload(String payload) {
        if (payload == null || payload.isBlank()) {
            return new JSONObject();
        }
        try {
            JSONObject obj = JSON.parseObject(payload);
            return obj == null ? new JSONObject() : obj;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static Long resolveDocId(TaskContext ctx, JSONObject payload) {
        if (payload != null && payload.getLong(TaskTypes.PAYLOAD_DOC_ID) != null) {
            return payload.getLong(TaskTypes.PAYLOAD_DOC_ID);
        }
        if (ctx != null && StrUtil.isNotBlank(ctx.bizId())) {
            try {
                return Long.valueOf(ctx.bizId().trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Long extractLegacyId(String remark) {
        if (remark == null || !remark.startsWith(LEGACY_REMARK_PREFIX)) {
            return null;
        }
        try {
            return Long.valueOf(remark.substring(LEGACY_REMARK_PREFIX.length()).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private record ChunkPrepareResult(List<KnowsKnowledgeChunk> currentChunks, List<Long> obsoleteChunkIds) {
    }

    private record EmbedBatchOutput(List<float[]> vectors, String model) {
    }
}
