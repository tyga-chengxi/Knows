package com.ruoyi.knows.m2.rag;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.domain.KnowsKnowledgeChunk;
import com.ruoyi.knows.domain.KnowsKnowledgeDocument;
import com.ruoyi.knows.mapper.KnowsKnowledgeChunkMapper;
import com.ruoyi.knows.mapper.KnowsKnowledgeDocumentMapper;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.rag.VectorPoint;
import com.ruoyi.knows.rag.ingest.KnowledgeIngestCoordinator;
import com.ruoyi.knows.rag.ingest.RagReconcileTask;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M2 L2 隔离库测试：知识上传异步入库→Qdrant 向量化 READY、失败不半可见与重试、
 * 删除立即不可见+清 Qdrant、版本化全量重建切 alias 与 RagReconcileTask 对账修复。
 */
class RagIngestPipelineIT extends AbstractM2RagIT {

    @Autowired
    private KnowledgeIngestCoordinator ingestCoordinator;

    @Autowired
    private KnowsKnowledgeDocumentMapper documentMapper;

    @Autowired
    private KnowsKnowledgeChunkMapper chunkMapper;

    @Autowired
    private RagReconcileTask reconcileTask;

    @Autowired
    private TestUserFactory userFactory;

    @BeforeEach
    void initEmbeddingStub() {
        stubDeterministicEmbedding();
    }

    @Test
    void uploadIngestRetryDeleteReindexAndReconcile_shouldMaintainMySqlQdrantConsistency() {
        LoginUser owner = userFactory.createUser(3L);
        String md = "# MySQL InnoDB MVCC\nInnoDB 通过 undo log 与 ReadView 实现非锁定一致性读。\n\n"
                + "## 间隙锁\n可重复读隔离级别下使用 Next-Key Lock 防止幻读。";
        MockMultipartFile file = new MockMultipartFile(
                "file", "mysql-mvcc.md", "text/markdown", md.getBytes(StandardCharsets.UTF_8));

        // 1) 上传入库：HTTP 侧立即返回 PROCESSING，消费 RAG_INGEST 后原子置 READY 且写入 Qdrant
        KnowledgeIngestCoordinator.UploadIngestResult uploaded = ingestCoordinator.submitUpload(
                file, "", "mysql-mvcc.md", "1", 1L, owner.getUserId());
        assertNotNull(uploaded.docId());
        assertEquals(KnowsKnowledgeDocument.STATUS_PROCESSING, uploaded.status());

        outboxRelay.relayOnce();
        assertTrue(drainStreamOnce(TaskStream.RAG_INGEST) >= 1);

        KnowsKnowledgeDocument readyDoc = documentMapper.selectById(uploaded.docId());
        assertEquals(KnowsKnowledgeDocument.STATUS_READY, readyDoc.getStatus());
        assertTrue(readyDoc.getChunkCount() >= 2);
        String activeColl = collectionManager.activeCollection();
        assertTrue(vectorStore.countPoints(activeColl) >= readyDoc.getChunkCount());

        // 2) 中途 Embedding 失败保持非 READY（不半可见），修复后重试成功
        Mockito.reset(embeddingModel);
        Mockito.when(embeddingModel.embed(Mockito.anyList()))
                .thenThrow(new RuntimeException("simulated embed failure"));
        MockMultipartFile failFile = new MockMultipartFile(
                "file", "redis-aof.md", "text/markdown",
                "# Redis 持久化\nAOF 重写通过子进程压缩命令日志。".getBytes(StandardCharsets.UTF_8));
        KnowledgeIngestCoordinator.UploadIngestResult failedUpload = ingestCoordinator.submitUpload(
                failFile, "", "redis-aof.md", "1", 1L, owner.getUserId());
        outboxRelay.relayOnce();
        drainStreamOnce(TaskStream.RAG_INGEST);

        KnowsKnowledgeDocument notReady = documentMapper.selectById(failedUpload.docId());
        assertNotEquals(KnowsKnowledgeDocument.STATUS_READY, notReady.getStatus(), "中途失败绝不可半可见");

        stubDeterministicEmbedding();
        ingestCoordinator.retryDocument(failedUpload.docId(), owner.getUserId(), true, true);
        outboxRelay.relayOnce();
        drainStreamOnce(TaskStream.RAG_INGEST);
        assertEquals(KnowsKnowledgeDocument.STATUS_READY,
                documentMapper.selectById(failedUpload.docId()).getStatus());

        // 3) 版本化全量重建 RAG_REINDEX 建新集合并原子切换 alias
        KnowledgeIngestCoordinator.ReindexSubmitResult reindex = ingestCoordinator.submitReindex(owner.getUserId());
        assertNotEquals(activeColl, reindex.collectionName());
        outboxRelay.relayOnce();
        drainStreamOnce(TaskStream.RAG_INGEST);
        assertEquals(reindex.collectionName(), collectionManager.activeCollection());

        // 4) 对账任务检出并清除 Qdrant 孤儿点
        long orphanPointId = 999_999L;
        vectorStore.upsertBatch(reindex.collectionName(), List.of(
                new VectorPoint(orphanPointId, deterministicVector("孤儿向量"), Map.of("doc_id", 999_999L))));
        RagReconcileTask.ReconcileReport report = reconcileTask.reconcileNow();
        assertTrue(report.vectorStoreEnabled());
        assertTrue(report.orphanDeleted() >= 1);

        // 5) 删除文档立即不可见 + RAG_DELETE 清理 Qdrant 点
        List<KnowsKnowledgeChunk> beforeDelete = chunkMapper.selectList(
                new LambdaQueryWrapper<KnowsKnowledgeChunk>().eq(KnowsKnowledgeChunk::getDocId, uploaded.docId()));
        assertFalse(beforeDelete.isEmpty());
        ingestCoordinator.markDocumentDeletedAndEnqueue(uploaded.docId());
        assertNull(documentMapper.selectById(uploaded.docId()));

        outboxRelay.relayOnce();
        drainStreamOnce(TaskStream.RAG_INGEST);
        long remain = vectorStore.countPoints(collectionManager.activeCollection());
        assertTrue(remain < report.qdrantPointCount());
    }
}
