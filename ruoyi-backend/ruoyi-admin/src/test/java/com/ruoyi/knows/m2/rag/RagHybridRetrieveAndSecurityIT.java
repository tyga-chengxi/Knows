package com.ruoyi.knows.m2.rag;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.domain.KnowsKnowledgeChunk;
import com.ruoyi.knows.domain.KnowsKnowledgeDocument;
import com.ruoyi.knows.mapper.KnowsKnowledgeChunkMapper;
import com.ruoyi.knows.mapper.KnowsKnowledgeDocumentMapper;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.rag.RagRetrievalResult;
import com.ruoyi.knows.rag.VectorPoint;
import com.ruoyi.knows.rag.ingest.KnowledgeIngestCoordinator;
import com.ruoyi.knows.rag.retrieve.HybridRagEngine;
import com.ruoyi.knows.rag.retrieve.RagRetrieveOptions;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M2 L2 隔离库测试：Qdrant 真余弦 + MySQL ngram FULLTEXT + RRF 混合检索、
 * 非法 candidateLimit 拒绝与回 MySQL 二次权限复核零越权泄漏红线。
 */
class RagHybridRetrieveAndSecurityIT extends AbstractM2RagIT {

    @Autowired
    private KnowledgeIngestCoordinator ingestCoordinator;

    @Autowired
    private KnowsKnowledgeDocumentMapper documentMapper;

    @Autowired
    private KnowsKnowledgeChunkMapper chunkMapper;

    @Autowired
    private HybridRagEngine hybridRagEngine;

    @Autowired
    private TestUserFactory userFactory;

    @BeforeEach
    void initEmbeddingStub() {
        stubDeterministicEmbedding();
    }

    @Test
    void hybridRetrieve_shouldCombineDenseFulltextAndBlockAllUnauthorizedQdrantPoints() {
        LoginUser alice = userFactory.createUser(5L);
        LoginUser bob = userFactory.createUser(5L);

        // 1) 写入一条公开文档（所有人可见）
        MockMultipartFile pubFile = new MockMultipartFile(
                "file", "innodb-mvcc.md", "text/markdown",
                "# InnoDB MVCC\nMySQL InnoDB MVCC 依靠 ReadView 和 undo log 版本链实现快照读，避免读写阻塞。".getBytes(StandardCharsets.UTF_8));
        KnowledgeIngestCoordinator.UploadIngestResult pub = ingestCoordinator.submitUpload(
                pubFile, "", "innodb-mvcc.md", "1", 1L, alice.getUserId());
        outboxRelay.relayOnce();
        drainStreamOnce(TaskStream.RAG_INGEST);
        assertEquals(KnowsKnowledgeDocument.STATUS_READY, documentMapper.selectById(pub.docId()).getStatus());

        // 2) 越权红线：构造他人私有切片 + 未 READY 切片 + 未授权标签切片，并刻意伪造 public payload 注入 Qdrant
        String coll = collectionManager.activeCollection();
        KnowsKnowledgeDocument privateDoc = insertDoc(alice.getUserId(), "Alice私有薪资方案", "0", "", KnowsKnowledgeDocument.STATUS_READY);
        KnowsKnowledgeChunk privateChunk = insertChunk(privateDoc.getDocId(), "私有薪资方案", "InnoDB MVCC private-secret 仅 Alice 可见", KnowsKnowledgeChunk.STATUS_READY, coll);

        KnowsKnowledgeDocument unreadyDoc = insertDoc(alice.getUserId(), "未就绪草稿", "1", "", KnowsKnowledgeDocument.STATUS_PROCESSING);
        KnowsKnowledgeChunk unreadyChunk = insertChunk(unreadyDoc.getDocId(), "未就绪草稿", "InnoDB MVCC 未审核草稿内容", KnowsKnowledgeChunk.STATUS_PENDING, coll);

        KnowsKnowledgeDocument restrictedTagDoc = insertDoc(alice.getUserId(), "高密内部标签文档", "1", "vip_restricted_tag", KnowsKnowledgeDocument.STATUS_READY);
        KnowsKnowledgeChunk restrictedChunk = insertChunk(restrictedTagDoc.getDocId(), "高密内部标签文档", "InnoDB MVCC 仅授权标签可见", KnowsKnowledgeChunk.STATUS_READY, coll);

        // 伪造公开 payload 绕过向量库预过滤，测试 MySQL 二次权限复核必须 100% 拦截
        float[] queryLikeVec = deterministicVector("InnoDB MVCC");
        Map<String, Object> spoofedPayload = Map.of("is_public", "1", "status", "READY", "owner_id", bob.getUserId());
        vectorStore.upsertBatch(coll, List.of(
                new VectorPoint(privateChunk.getChunkId(), queryLikeVec, spoofedPayload),
                new VectorPoint(unreadyChunk.getChunkId(), queryLikeVec, spoofedPayload),
                new VectorPoint(restrictedChunk.getChunkId(), queryLikeVec, spoofedPayload)
        ));

        // 3) Bob 执行混合检索：只能召回公开文档，3 条越权/非 READY 伪造点全部被 MySQL 复核拦截
        RagRetrieveOptions opts = RagRetrieveOptions.of(50, 5, false, 0.35);
        RagRetrievalResult res = hybridRagEngine.retrieve("InnoDB MVCC 快照读", bob.getUserId(), 1L, opts);
        assertFalse(res.items().isEmpty(), "公开文档应被混合检索命中");
        assertTrue(res.visibilityFilteredCount() >= 3, "全部 3 条越权/非 READY 切片须被回表复核拦截");
        for (Map<String, Object> item : res.items()) {
            String content = String.valueOf(item.get("content"));
            assertFalse(content.contains("private-secret"), "严禁泄漏他人私有内容");
            assertFalse(content.contains("未审核草稿"), "严禁泄漏非 READY 内容");
            assertFalse(content.contains("仅授权标签可见"), "严禁泄漏未授权标签内容");
        }
        assertTrue(res.formattedContext().contains("<<<RAG_CONTEXT>>>"));

        // 4) 非法 candidateLimit <= 0 必须拒绝
        assertThrows(IllegalArgumentException.class,
                () -> hybridRagEngine.retrieve("MVCC", bob.getUserId(), 1L, RagRetrieveOptions.of(0, 5, false, 0.35)));
        assertThrows(IllegalArgumentException.class,
                () -> hybridRagEngine.retrieve("MVCC", bob.getUserId(), 1L, RagRetrieveOptions.of(-1, 5, false, 0.35)));
    }

    private KnowsKnowledgeDocument insertDoc(Long ownerId, String title, String isPublic, String tags, String status) {
        KnowsKnowledgeDocument doc = new KnowsKnowledgeDocument();
        doc.setOwnerId(ownerId);
        doc.setTitle(title);
        doc.setIsPublic(isPublic);
        doc.setTags(tags);
        doc.setSource("it-security.md");
        doc.setCareerId(1L);
        doc.setStatus(status);
        doc.setVersion(1);
        doc.setChunkCount(1);
        documentMapper.insert(doc);
        return doc;
    }

    private KnowsKnowledgeChunk insertChunk(Long docId, String title, String content, String status, String collection) {
        KnowsKnowledgeChunk c = new KnowsKnowledgeChunk();
        c.setDocId(docId);
        c.setChunkIndex(0);
        c.setTitle(title);
        c.setContent(content);
        c.setCharCount(content.length());
        c.setTokenCount(20);
        c.setContentHash(com.ruoyi.knows.rag.ingest.RagChunkSplitter.sha256(content));
        c.setStatus(status);
        c.setQdrantCollection(collection);
        chunkMapper.insert(c);
        return c;
    }
}
