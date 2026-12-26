package com.ruoyi.knows.rag.ingest;

import com.ruoyi.knows.config.KnowsLockNames;
import com.ruoyi.knows.config.KnowsRagConfig;
import com.ruoyi.knows.mapper.KnowsKnowledgeChunkMapper;
import com.ruoyi.knows.rag.VectorStore;
import com.ruoyi.knows.rag.store.QdrantHttpVectorStore;
import com.ruoyi.knows.rag.store.RagCollectionManager;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * M2 MySQL-Qdrant 定期对账任务（{@code @Scheduled} + {@code @SchedulerLock(KnowsLockNames.RAG_RECONCILE)}）。
 *
 * <p>比对 MySQL {@code READY} 切片与 Qdrant 激活集合中的向量点：
 * <ul>
 *   <li>孤儿点（Qdrant 有但 DB 已删/非 READY）：立即批量删除；</li>
 *   <li>缺失切片（DB READY 但 Qdrant 缺失或集合名漂移）：按归属文档补投 {@code RAG_INGEST} 修复。</li>
 * </ul>
 * 同时支持管理端通过 {@code POST /knows/knowledge/reconcile} 手动触发。</p>
 */
@Component
public class RagReconcileTask {

    private static final Logger log = LoggerFactory.getLogger(RagReconcileTask.class);
    private static final int MISMATCH_BATCH_LIMIT = 200;

    private final KnowsKnowledgeChunkMapper chunkMapper;
    private final VectorStore vectorStore;
    private final RagCollectionManager collectionManager;
    private final KnowledgeIngestCoordinator ingestCoordinator;
    private final KnowsRagConfig ragConfig;

    @Value("${knows.worker.scheduled-enabled:true}")
    private boolean scheduledEnabled;

    public RagReconcileTask(KnowsKnowledgeChunkMapper chunkMapper,
                            VectorStore vectorStore,
                            RagCollectionManager collectionManager,
                            KnowledgeIngestCoordinator ingestCoordinator,
                            KnowsRagConfig ragConfig) {
        this.chunkMapper = chunkMapper;
        this.vectorStore = vectorStore;
        this.collectionManager = collectionManager;
        this.ingestCoordinator = ingestCoordinator;
        this.ragConfig = ragConfig;
    }

    /** 每日凌晨 04:00 定时对账（受 ShedLock 多实例互斥与 scheduled-enabled 开关控制） */
    @Scheduled(cron = "${knows.rag.reconcile-cron:0 0 4 * * ?}")
    @SchedulerLock(name = KnowsLockNames.RAG_RECONCILE, lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void scheduledReconcile() {
        if (!scheduledEnabled) {
            return;
        }
        try {
            reconcileNow();
        } catch (Exception e) {
            log.error("RAG 定期对账执行失败: {}", e.getMessage(), e);
        }
    }

    /** 立即执行一次 MySQL 与 Qdrant 对账（定时任务与管理端手动触发共用） */
    public ReconcileReport reconcileNow() {
        String collection = collectionManager.activeCollection();
        List<Long> dbReadyIds = chunkMapper.selectReadyChunkIds();
        Set<Long> dbReadySet = new HashSet<>(dbReadyIds == null ? List.of() : dbReadyIds);

        if (!vectorStore.isEnabled()) {
            log.info("RAG 对账跳过远端比对（Qdrant 未启用）collection={} dbReadyCount={}",
                    collection, dbReadySet.size());
            return new ReconcileReport(collection, dbReadySet.size(), 0L, 0, 0, false);
        }

        vectorStore.ensureCollection(collection, ragConfig.resolvedVectorDim());
        long qdrantBefore = vectorStore.countPoints(collection);
        int orphanDeleted = 0;
        Set<Long> missingDocIds = new LinkedHashSet<>();

        if (vectorStore instanceof QdrantHttpVectorStore qdrant) {
            Set<Long> qdrantIds = qdrant.scrollAllPointIds(collection);
            List<Long> orphanIds = new ArrayList<>();
            for (Long qid : qdrantIds) {
                if (!dbReadySet.contains(qid)) {
                    orphanIds.add(qid);
                }
            }
            if (!orphanIds.isEmpty()) {
                vectorStore.deleteByIds(collection, orphanIds);
                orphanDeleted = orphanIds.size();
            }

            List<Long> missingChunkIds = new ArrayList<>();
            for (Long dbId : dbReadySet) {
                if (!qdrantIds.contains(dbId)) {
                    missingChunkIds.add(dbId);
                }
            }
            if (!missingChunkIds.isEmpty()) {
                List<Long> docIds = chunkMapper.selectDistinctDocIdsByChunkIds(missingChunkIds);
                if (docIds != null) {
                    missingDocIds.addAll(docIds);
                }
            }
        }

        // 兜底检查集合名不一致的 READY 切片文档
        List<Long> mismatchedDocs = chunkMapper.selectMismatchedCollectionDocIds(collection, MISMATCH_BATCH_LIMIT);
        if (mismatchedDocs != null) {
            missingDocIds.addAll(mismatchedDocs);
        }

        String reasonTag = String.valueOf(Instant.now().getEpochSecond());
        int missingEnqueued = 0;
        for (Long docId : missingDocIds) {
            ingestCoordinator.enqueueReconcileIngest(docId, reasonTag);
            missingEnqueued++;
        }

        long qdrantAfter = vectorStore.countPoints(collection);
        collectionManager.updatePointCount(collection, qdrantAfter);
        log.info("RAG 对账完成 collection={} dbReady={} qdrantBefore={} qdrantAfter={} orphanDeleted={} missingDocsEnqueued={}",
                collection, dbReadySet.size(), qdrantBefore, qdrantAfter, orphanDeleted, missingEnqueued);
        return new ReconcileReport(collection, dbReadySet.size(), qdrantAfter, orphanDeleted, missingEnqueued, true);
    }

    /** 对账结果快照 */
    public record ReconcileReport(
            String collectionName,
            long dbReadyCount,
            long qdrantPointCount,
            int orphanDeleted,
            int missingDocsEnqueued,
            boolean vectorStoreEnabled
    ) {
    }
}
