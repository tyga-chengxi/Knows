package com.ruoyi.knows.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.domain.KnowsKnowledgeDocument;
import com.ruoyi.knows.rag.ingest.KnowledgeIngestCoordinator;
import com.ruoyi.knows.rag.ingest.RagReconcileTask;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface IKnowsKnowledgeService extends IService<KnowsKnowledge> {

    List<KnowsKnowledge> selectKnowledgeList(KnowsKnowledge knowledge);

    /** 分页查询（行级过滤已内置） */
    IPage<KnowsKnowledge> pageKnowledge(IPage<KnowsKnowledge> page, KnowsKnowledge knowledge);

    KnowsKnowledge selectKnowledgeById(Long id);

    int insertKnowledge(KnowsKnowledge knowledge);

    int updateKnowledge(KnowsKnowledge knowledge);

    int deleteKnowledgeById(Long id);

    int updateKnowledgeStatus(KnowsKnowledge knowledge);

    int upload(MultipartFile file, String tags, String sources, String isPublic, Long careerId);

    /** 知识上传（返回异步文档 ID/状态与兼容计数，受 knows.rag.async-ingest-enabled 控制） */
    KnowledgeIngestCoordinator.UploadIngestResult uploadDocument(
            MultipartFile file, String tags, String sources, String isPublic, Long careerId);

    /** 存量向量重建/修复（开启异步入库时提交 RAG_REINDEX 版本重建，否则走兼容壳同步重建） */
    int reindexVector();

    /** 异步提交版本化向量重建任务 */
    KnowledgeIngestCoordinator.ReindexSubmitResult submitReindexVector();

    /** 分页查询知识文档入库状态（行级可见性已内置） */
    IPage<KnowsKnowledgeDocument> pageDocuments(IPage<KnowsKnowledgeDocument> page, String title, String status);

    /** 查询单篇知识文档入库状态（含归属校验） */
    KnowsKnowledgeDocument selectDocumentById(Long docId);

    /** 重试文档异步入库 */
    KnowsKnowledgeDocument retryDocument(Long docId);

    /** 手动触发一次 MySQL-Qdrant 对账 */
    RagReconcileTask.ReconcileReport reconcileRagIndex();
}
