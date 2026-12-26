package com.ruoyi.knows.rag.ingest;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.config.KnowsRagConfig;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.domain.KnowsKnowledgeDocument;
import com.ruoyi.knows.domain.KnowsRagCollectionState;
import com.ruoyi.knows.mapper.KnowsKnowledgeChunkMapper;
import com.ruoyi.knows.mapper.KnowsKnowledgeDocumentMapper;
import com.ruoyi.knows.mapper.KnowsKnowledgeMapper;
import com.ruoyi.knows.queue.TaskQueue;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.queue.TaskSubmitRequest;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.queue.TaskView;
import com.ruoyi.knows.rag.store.RagCollectionManager;
import com.ruoyi.knows.service.rag.KnowledgeVectorIndexer;
import com.ruoyi.knows.storage.KnowledgeSourceRef;
import com.ruoyi.knows.storage.KnowledgeSourceStorage;
import com.ruoyi.knows.storage.StorageBuckets;
import com.ruoyi.knows.utils.DocumentParser;
import com.ruoyi.knows.utils.TextChunker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * M2 知识库异步入库编排器：解耦 HTTP 上传/CRUD 与耗时解析、Embedding 及 Qdrant 写入。
 *
 * <p>核心职责：
 * <ul>
 *   <li>上传：魔数校验 → 写 MinIO/local 私有桶 → 同事务落 {@code knows_knowledge_document(PROCESSING)}
 *       与兼容知识行并提交 {@code RAG_INGEST} 任务；事务失败补偿删除原文对象；</li>
 *   <li>CRUD 同步/删除：异步提交 {@code RAG_INGEST} / {@code RAG_DELETE}（删除先改 DB 立即可见性失效）；</li>
 *   <li>全量重建：准备新版本集合并提交 {@code RAG_REINDEX}，不再阻塞 HTTP；</li>
 *   <li>文档入库状态查询与失败重试（按 owner / 公共管理权校验归属）。</li>
 * </ul></p>
 */
@Component
public class KnowledgeIngestCoordinator {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIngestCoordinator.class);
    private static final String BIZ_TYPE_DOCUMENT = "RAG_DOCUMENT";
    private static final String BIZ_TYPE_COLLECTION = "RAG_COLLECTION";
    private static final String LEGACY_REMARK_PREFIX = "legacy_knowledge_id:";
    private static final int LEGACY_PREVIEW_MAX_CHARS = 2000;

    private final KnowsRagConfig ragConfig;
    private final KnowsKnowledgeDocumentMapper documentMapper;
    private final KnowsKnowledgeChunkMapper chunkMapper;
    private final KnowsKnowledgeMapper knowledgeMapper;
    private final KnowledgeSourceStorage sourceStorage;
    private final ObjectProvider<TaskQueue> taskQueueProvider;
    private final RagCollectionManager collectionManager;
    private final KnowledgeVectorIndexer legacyVectorIndexer;
    private final TransactionTemplate transactionTemplate;

    public KnowledgeIngestCoordinator(KnowsRagConfig ragConfig,
                                      KnowsKnowledgeDocumentMapper documentMapper,
                                      KnowsKnowledgeChunkMapper chunkMapper,
                                      KnowsKnowledgeMapper knowledgeMapper,
                                      KnowledgeSourceStorage sourceStorage,
                                      ObjectProvider<TaskQueue> taskQueueProvider,
                                      RagCollectionManager collectionManager,
                                      KnowledgeVectorIndexer legacyVectorIndexer,
                                      PlatformTransactionManager transactionManager) {
        this.ragConfig = ragConfig;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.knowledgeMapper = knowledgeMapper;
        this.sourceStorage = sourceStorage;
        this.taskQueueProvider = taskQueueProvider;
        this.collectionManager = collectionManager;
        this.legacyVectorIndexer = legacyVectorIndexer;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public boolean isAsyncIngestEnabled() {
        return ragConfig.isAsyncIngestEnabled();
    }

    /** 上传入口：按开关走异步入库流水线或旧同步兼容路径 */
    public UploadIngestResult uploadOrSyncLegacy(MultipartFile file, String tags, String sources,
                                                 String isPublic, Long careerId, Long userId) {
        if (isAsyncIngestEnabled()) {
            return submitUpload(file, tags, sources, isPublic, careerId, userId);
        }
        return uploadSyncLegacy(file, tags, sources, isPublic, careerId, userId);
    }

    /** 异步上传编排：校验 → 落 MinIO → 同事务写 document(PROCESSING) + 兼容行 + 提交 RAG_INGEST */
    public UploadIngestResult submitUpload(MultipartFile file, String tags, String sources,
                                           String isPublic, Long careerId, Long userId) {
        final KnowledgeSourceStorage.ValidatedSource validated;
        try {
            validated = sourceStorage.validate(file);
        } catch (Exception e) {
            throw new ServiceException("上传文件校验失败: " + e.getMessage());
        }
        final KnowledgeSourceRef ref = sourceStorage.store(
                validated.content(), validated.fileName(), validated.ext());
        String pub = "1".equals(isPublic) ? "1" : "0";
        String effectiveSource = sources != null ? sources : validated.fileName();
        String preview = buildLegacyPreview(validated);
        try {
            UploadIngestResult result = transactionTemplate.execute(status -> {
                KnowsKnowledgeDocument doc = new KnowsKnowledgeDocument();
                doc.setOwnerId(userId);
                doc.setTitle(truncate(validated.fileName(), 255));
                doc.setTags(tags == null ? "" : tags);
                doc.setSource(truncate(effectiveSource, 255));
                doc.setIsPublic(pub);
                doc.setCareerId(careerId);
                doc.setSourceBucket(StorageBuckets.KNOWLEDGE_SRC);
                doc.setSourceObjectKey(ref.objectKey());
                doc.setSourceStorageProvider(ref.storageProvider());
                doc.setSourceFileName(ref.fileName());
                doc.setSourceFileType(ref.fileType());
                doc.setSourceFileSize(ref.fileSize());
                doc.setSourceFileHash(ref.fileHash());
                doc.setStatus(KnowsKnowledgeDocument.STATUS_PROCESSING);
                doc.setVersion(1);
                doc.setChunkCount(0);
                documentMapper.insert(doc);

                // 兼容旧管理端列表与 M1 对象元数据检查：不同步解析大文件、不同步调远端向量模型
                KnowsKnowledge legacy = new KnowsKnowledge();
                legacy.setTitle(truncate(validated.fileName(), 255));
                legacy.setContent(preview);
                legacy.setTags(tags);
                legacy.setSource(effectiveSource);
                legacy.setStatus("0");
                legacy.setUserId(userId);
                legacy.setIsPublic(pub);
                legacy.setCareerId(careerId);
                legacy.setRemark("doc_id:" + doc.getDocId());
                sourceStorage.applyMetadata(legacy, ref);
                knowledgeMapper.insert(legacy);

                String taskKey = ingestTaskKey(doc.getDocId(), doc.getVersion());
                submitIngestTask(doc.getDocId(), doc.getVersion(), null, userId, taskKey);
                return new UploadIngestResult(doc.getDocId(), doc.getStatus(), 1, taskKey);
            });
            if (result == null) {
                sourceStorage.deleteQuietly(ref);
                return new UploadIngestResult(null, KnowsKnowledgeDocument.STATUS_FAILED, 0, null);
            }
            return result;
        } catch (RuntimeException e) {
            sourceStorage.deleteQuietly(ref);
            log.warn("异步知识上传入库失败已补偿删除对象 key={}: {}", ref.objectKey(), e.getMessage());
            throw e;
        }
    }

    /** 单条知识 CRUD 新增/修改同步到文档主表并提交异步 RAG_INGEST（不阻塞 HTTP） */
    public Long submitSingleSync(KnowsKnowledge knowledge) {
        if (knowledge == null || knowledge.getKnowledgeId() == null) {
            return null;
        }
        String legacyRemark = LEGACY_REMARK_PREFIX + knowledge.getKnowledgeId();
        return transactionTemplate.execute(status -> {
            KnowsKnowledgeDocument doc = documentMapper.selectOne(
                    new LambdaQueryWrapper<KnowsKnowledgeDocument>()
                            .eq(KnowsKnowledgeDocument::getRemark, legacyRemark)
                            .last("LIMIT 1"));
            if (doc == null) {
                doc = new KnowsKnowledgeDocument();
                doc.setOwnerId(knowledge.getUserId() == null ? 1L : knowledge.getUserId());
                doc.setTitle(truncate(StrUtil.blankToDefault(knowledge.getTitle(), "未命名知识"), 255));
                doc.setTags(StrUtil.nullToEmpty(knowledge.getTags()));
                doc.setSource(truncate(StrUtil.nullToEmpty(knowledge.getSource()), 255));
                doc.setIsPublic("1".equals(knowledge.getIsPublic()) ? "1" : "0");
                doc.setCareerId(knowledge.getCareerId());
                doc.setSourceBucket(StorageBuckets.KNOWLEDGE_SRC);
                doc.setSourceObjectKey(StrUtil.nullToEmpty(knowledge.getSourceObjectKey()));
                doc.setSourceStorageProvider(StrUtil.nullToEmpty(knowledge.getSourceStorageProvider()));
                doc.setSourceFileName(StrUtil.nullToEmpty(knowledge.getSourceFileName()));
                doc.setSourceFileType(StrUtil.nullToEmpty(knowledge.getSourceFileType()));
                doc.setSourceFileSize(knowledge.getSourceFileSize() == null ? 0L : knowledge.getSourceFileSize());
                doc.setSourceFileHash(StrUtil.nullToEmpty(knowledge.getSourceFileHash()));
                doc.setStatus(KnowsKnowledgeDocument.STATUS_PROCESSING);
                doc.setVersion(1);
                doc.setChunkCount(0);
                doc.setRemark(legacyRemark);
                documentMapper.insert(doc);
            } else {
                int nextVersion = (doc.getVersion() == null ? 1 : doc.getVersion()) + 1;
                doc.setTitle(truncate(StrUtil.blankToDefault(knowledge.getTitle(), doc.getTitle()), 255));
                doc.setTags(StrUtil.nullToEmpty(knowledge.getTags()));
                doc.setSource(truncate(StrUtil.nullToEmpty(knowledge.getSource()), 255));
                doc.setIsPublic("1".equals(knowledge.getIsPublic()) ? "1" : "0");
                doc.setCareerId(knowledge.getCareerId());
                doc.setStatus(KnowsKnowledgeDocument.STATUS_PROCESSING);
                doc.setVersion(nextVersion);
                doc.setErrorCode(null);
                doc.setErrorMsg(null);
                documentMapper.updateById(doc);
            }
            String taskKey = ingestTaskKey(doc.getDocId(), doc.getVersion());
            submitIngestTask(doc.getDocId(), doc.getVersion(), knowledge.getKnowledgeId(), doc.getOwnerId(), taskKey);
            return doc.getDocId();
        });
    }

    /** 知识删除：先事务将文档与切片置 DELETED（检索立即可见性失效），再提交 RAG_DELETE 异步清 Qdrant 点 */
    public void markDeletedAndEnqueue(Long legacyKnowledgeId) {
        if (legacyKnowledgeId == null) {
            return;
        }
        KnowsKnowledgeDocument doc = documentMapper.selectOne(
                new LambdaQueryWrapper<KnowsKnowledgeDocument>()
                        .eq(KnowsKnowledgeDocument::getRemark, LEGACY_REMARK_PREFIX + legacyKnowledgeId)
                        .last("LIMIT 1"));
        if (doc != null) {
            markDocumentDeletedAndEnqueue(doc.getDocId());
        }
    }

    /** 按文档 ID 标记删除并提交 RAG_DELETE 任务 */
    public void markDocumentDeletedAndEnqueue(Long docId) {
        if (docId == null) {
            return;
        }
        transactionTemplate.executeWithoutResult(status -> {
            KnowsKnowledgeDocument doc = documentMapper.selectById(docId);
            if (doc == null) {
                return;
            }
            List<Long> chunkIds = chunkMapper.selectAllChunkIdsByDocId(docId);
            chunkMapper.markChunksDeletedByDocId(docId);
            documentMapper.update(null, new LambdaUpdateWrapper<KnowsKnowledgeDocument>()
                    .eq(KnowsKnowledgeDocument::getDocId, docId)
                    .set(KnowsKnowledgeDocument::getStatus, KnowsKnowledgeDocument.STATUS_DELETED)
                    .set(KnowsKnowledgeDocument::getChunkCount, 0)
                    .set(KnowsKnowledgeDocument::getUpdateTime, new Date()));
            documentMapper.deleteById(docId);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put(TaskTypes.PAYLOAD_DOC_ID, docId);
            if (chunkIds != null && !chunkIds.isEmpty()) {
                payload.put("chunkIds", chunkIds);
            }
            if (StrUtil.isNotBlank(doc.getSourceObjectKey())) {
                payload.put("sourceObjectKey", doc.getSourceObjectKey());
            }
            requireTaskQueue().submit(TaskSubmitRequest.builder()
                    .taskKey("rag-delete:" + docId)
                    .taskType(TaskTypes.RAG_DELETE)
                    .stream(TaskStream.RAG_INGEST)
                    .bizType(BIZ_TYPE_DOCUMENT)
                    .bizId(String.valueOf(docId))
                    .userId(doc.getOwnerId())
                    .payload(JSON.toJSONString(payload))
                    .maxAttempts(TaskTypes.DEFAULT_MAX_ATTEMPTS)
                    .build());
        });
    }

    /** 知识启停状态联动：停用时立即隐藏并清理向量，启用时重新入库 */
    public void syncStatusChange(KnowsKnowledge knowledge) {
        if (knowledge == null || knowledge.getKnowledgeId() == null || !isAsyncIngestEnabled()) {
            return;
        }
        if ("1".equals(knowledge.getStatus())) {
            markDeletedAndEnqueue(knowledge.getKnowledgeId());
        } else if ("0".equals(knowledge.getStatus())) {
            submitSingleSync(knowledge);
        }
    }

    /** 异步提交全量版本化重建任务（创建新版本集合，消费端重嵌对账后原子切 alias） */
    public ReindexSubmitResult submitReindex(Long operatorUserId) {
        KnowsRagCollectionState next = collectionManager.prepareNextCollection(
                ragConfig.resolvedEmbeddingModel(), ragConfig.resolvedVectorDim());
        String collName = next.getCollectionName();
        String taskKey = "rag-reindex:" + collName;
        Map<String, Object> payload = Map.of(TaskTypes.PAYLOAD_COLLECTION, collName);
        TaskView view = requireTaskQueue().submit(TaskSubmitRequest.builder()
                .taskKey(taskKey)
                .taskType(TaskTypes.RAG_REINDEX)
                .stream(TaskStream.RAG_INGEST)
                .bizType(BIZ_TYPE_COLLECTION)
                .bizId(collName)
                .userId(operatorUserId)
                .payload(JSON.toJSONString(payload))
                .maxAttempts(TaskTypes.BIZ_MAX_ATTEMPTS)
                .build());
        return new ReindexSubmitResult(collName, taskKey, view.taskId());
    }

    /** 文档列表分页（按归属与公开管理权过滤） */
    public IPage<KnowsKnowledgeDocument> pageDocuments(IPage<KnowsKnowledgeDocument> page,
                                                       String title, String status,
                                                       Long currentUserId, boolean isAdmin, boolean canManagePublic) {
        LambdaQueryWrapper<KnowsKnowledgeDocument> wrapper = new LambdaQueryWrapper<>();
        if (!isAdmin && !canManagePublic) {
            wrapper.and(w -> w.eq(KnowsKnowledgeDocument::getIsPublic, "1")
                    .or(o -> o.eq(KnowsKnowledgeDocument::getOwnerId, currentUserId)));
        }
        if (StrUtil.isNotBlank(title)) {
            wrapper.like(KnowsKnowledgeDocument::getTitle, title.trim());
        }
        if (StrUtil.isNotBlank(status)) {
            wrapper.eq(KnowsKnowledgeDocument::getStatus, status.trim().toUpperCase());
        }
        wrapper.orderByDesc(KnowsKnowledgeDocument::getDocId);
        return documentMapper.selectPage(page, wrapper);
    }

    /** 文档详情查询（含归属校验） */
    public KnowsKnowledgeDocument getDocumentById(Long docId, Long currentUserId,
                                                  boolean isAdmin, boolean canManagePublic) {
        if (docId == null) {
            throw new ServiceException("文档ID不能为空");
        }
        KnowsKnowledgeDocument doc = documentMapper.selectById(docId);
        if (doc == null) {
            return null;
        }
        if (!isAdmin && !canManagePublic) {
            boolean visible = "1".equals(doc.getIsPublic())
                    || (currentUserId != null && currentUserId.equals(doc.getOwnerId()));
            if (!visible) {
                throw new ServiceException("无权访问该知识文档");
            }
        }
        return doc;
    }

    /** 重试文档异步入库（递增版本号防止复用终态 taskKey，重置为 PROCESSING 并入队） */
    public KnowsKnowledgeDocument retryDocument(Long docId, Long operatorUserId,
                                                boolean isAdmin, boolean canManagePublic) {
        if (docId == null) {
            throw new ServiceException("文档ID不能为空");
        }
        KnowsKnowledgeDocument doc = documentMapper.selectById(docId);
        if (doc == null || KnowsKnowledgeDocument.STATUS_DELETED.equals(doc.getStatus())) {
            throw new ServiceException("知识文档不存在或已删除");
        }
        boolean manageable = isAdmin
                || (operatorUserId != null && operatorUserId.equals(doc.getOwnerId()))
                || ("1".equals(doc.getIsPublic()) && canManagePublic);
        if (!manageable) {
            throw new ServiceException("无权重试该知识文档");
        }
        if (KnowsKnowledgeDocument.STATUS_PROCESSING.equals(doc.getStatus())) {
            throw new ServiceException("该知识文档正在处理中，请稍候");
        }
        return transactionTemplate.execute(status -> {
            int nextVersion = (doc.getVersion() == null ? 1 : doc.getVersion()) + 1;
            documentMapper.update(null, new LambdaUpdateWrapper<KnowsKnowledgeDocument>()
                    .eq(KnowsKnowledgeDocument::getDocId, docId)
                    .set(KnowsKnowledgeDocument::getStatus, KnowsKnowledgeDocument.STATUS_PROCESSING)
                    .set(KnowsKnowledgeDocument::getVersion, nextVersion)
                    .set(KnowsKnowledgeDocument::getErrorCode, null)
                    .set(KnowsKnowledgeDocument::getErrorMsg, null)
                    .set(KnowsKnowledgeDocument::getUpdateTime, new Date()));
            String taskKey = ingestTaskKey(docId, nextVersion);
            submitIngestTask(docId, nextVersion, extractLegacyId(doc.getRemark()), operatorUserId, taskKey, true);
            return documentMapper.selectById(docId);
        });
    }

    /** 供对账任务按文档补投缺失切片的幂等入库任务 */
    public void enqueueReconcileIngest(Long docId, String reasonTag) {
        KnowsKnowledgeDocument doc = documentMapper.selectById(docId);
        if (doc == null || KnowsKnowledgeDocument.STATUS_DELETED.equals(doc.getStatus())) {
            return;
        }
        String taskKey = "rag-reconcile:" + docId + ":" + reasonTag;
        submitIngestTask(docId, doc.getVersion() == null ? 1 : doc.getVersion(),
                extractLegacyId(doc.getRemark()), doc.getOwnerId(), taskKey, true);
    }

    private UploadIngestResult uploadSyncLegacy(MultipartFile file, String tags, String sources,
                                                String isPublic, Long careerId, Long userId) {
        final KnowledgeSourceStorage.ValidatedSource validated;
        final List<String> chunks;
        try {
            validated = sourceStorage.validate(file);
            chunks = TextChunker.chunk(DocumentParser.parse(file));
        } catch (Exception e) {
            throw new ServiceException("上传文件解析失败: " + e.getMessage());
        }
        if (chunks.isEmpty()) {
            return new UploadIngestResult(null, KnowsKnowledgeDocument.STATUS_READY, 0, null);
        }
        final KnowledgeSourceRef ref = sourceStorage.store(
                validated.content(), validated.fileName(), validated.ext());
        String pub = "1".equals(isPublic) ? "1" : "0";
        final List<KnowsKnowledge> inserted;
        try {
            inserted = transactionTemplate.execute(status -> {
                List<KnowsKnowledge> saved = new ArrayList<>(chunks.size());
                for (int i = 0; i < chunks.size(); i++) {
                    KnowsKnowledge record = new KnowsKnowledge();
                    record.setTitle(chunks.size() > 1 ? validated.fileName() + "_" + (i + 1) : validated.fileName());
                    record.setContent(chunks.get(i));
                    record.setTags(tags);
                    record.setSource(sources != null ? sources : validated.fileName());
                    record.setStatus("0");
                    record.setUserId(userId);
                    record.setIsPublic(pub);
                    record.setCareerId(careerId);
                    sourceStorage.applyMetadata(record, ref);
                    knowledgeMapper.insert(record);
                    saved.add(record);
                }
                return saved;
            });
        } catch (RuntimeException e) {
            sourceStorage.deleteQuietly(ref);
            throw e;
        }
        if (inserted == null) {
            sourceStorage.deleteQuietly(ref);
            return new UploadIngestResult(null, KnowsKnowledgeDocument.STATUS_FAILED, 0, null);
        }
        for (KnowsKnowledge record : inserted) {
            legacyVectorIndexer.index(record);
        }
        return new UploadIngestResult(null, KnowsKnowledgeDocument.STATUS_READY, inserted.size(), null);
    }

    private void submitIngestTask(Long docId, int version, Long legacyKnowledgeId, Long userId, String taskKey) {
        submitIngestTask(docId, version, legacyKnowledgeId, userId, taskKey, false);
    }

    private void submitIngestTask(Long docId, int version, Long legacyKnowledgeId, Long userId,
                                  String taskKey, boolean forceReembed) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put(TaskTypes.PAYLOAD_DOC_ID, docId);
        payload.put("version", version);
        if (legacyKnowledgeId != null) {
            payload.put("legacyKnowledgeId", legacyKnowledgeId);
        }
        if (forceReembed) {
            payload.put("forceReembed", true);
        }
        requireTaskQueue().submit(TaskSubmitRequest.builder()
                .taskKey(taskKey)
                .taskType(TaskTypes.RAG_INGEST)
                .stream(TaskStream.RAG_INGEST)
                .bizType(BIZ_TYPE_DOCUMENT)
                .bizId(String.valueOf(docId))
                .userId(userId)
                .payload(JSON.toJSONString(payload))
                .maxAttempts(TaskTypes.BIZ_MAX_ATTEMPTS)
                .build());
    }

    private TaskQueue requireTaskQueue() {
        TaskQueue queue = taskQueueProvider.getIfAvailable();
        if (queue == null) {
            throw new IllegalStateException("任务队列 TaskQueue 尚未装配，无法提交 RAG 异步任务");
        }
        return queue;
    }

    private static String ingestTaskKey(Long docId, Integer version) {
        return "rag-ingest:" + docId + ":v" + (version == null ? 1 : version);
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

    private static String buildLegacyPreview(KnowledgeSourceStorage.ValidatedSource validated) {
        String ext = validated.ext();
        if ("txt".equals(ext) || "md".equals(ext)) {
            String raw = new String(validated.content(), StandardCharsets.UTF_8).trim();
            if (!raw.isEmpty()) {
                return raw.length() > LEGACY_PREVIEW_MAX_CHARS ? raw.substring(0, LEGACY_PREVIEW_MAX_CHARS) : raw;
            }
        }
        return "异步解析入库中：" + validated.fileName();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() > max ? s.substring(0, max) : s;
    }

    /** 上传结果（兼容旧 count 与新异步 docId/status） */
    public record UploadIngestResult(Long docId, String status, int savedLegacyCount, String taskKey) {
    }

    /** 异步重建提交结果 */
    public record ReindexSubmitResult(String collectionName, String taskKey, Long taskId) {
    }
}
