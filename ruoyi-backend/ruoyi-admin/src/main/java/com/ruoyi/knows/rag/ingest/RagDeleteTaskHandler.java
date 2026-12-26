package com.ruoyi.knows.rag.ingest;

import cn.hutool.core.util.StrUtil;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.knows.domain.KnowsRagCollectionState;
import com.ruoyi.knows.mapper.KnowsKnowledgeChunkMapper;
import com.ruoyi.knows.queue.TaskContext;
import com.ruoyi.knows.queue.TaskHandler;
import com.ruoyi.knows.queue.TaskPermanentException;
import com.ruoyi.knows.queue.TaskRetryableException;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.rag.VectorStore;
import com.ruoyi.knows.rag.store.RagCollectionManager;
import com.ruoyi.knows.storage.KnowledgeSourceStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * M2 知识文档删除向量清理处理器（消费 {@link TaskTypes#RAG_DELETE}）。
 *
 * <p>数据库已在提交前将文档与切片置为 {@code DELETED}（检索立即可见性失效）；
 * 本处理器异步幂等删除 Qdrant 对应向量点并回收对象存储原文。</p>
 */
@Component
public class RagDeleteTaskHandler implements TaskHandler {

    private static final Logger log = LoggerFactory.getLogger(RagDeleteTaskHandler.class);

    private final KnowsKnowledgeChunkMapper chunkMapper;
    private final VectorStore vectorStore;
    private final RagCollectionManager collectionManager;
    private final KnowledgeSourceStorage sourceStorage;

    public RagDeleteTaskHandler(KnowsKnowledgeChunkMapper chunkMapper,
                                VectorStore vectorStore,
                                RagCollectionManager collectionManager,
                                KnowledgeSourceStorage sourceStorage) {
        this.chunkMapper = chunkMapper;
        this.vectorStore = vectorStore;
        this.collectionManager = collectionManager;
        this.sourceStorage = sourceStorage;
    }

    @Override
    public String taskType() {
        return TaskTypes.RAG_DELETE;
    }

    @Override
    public void handle(TaskContext ctx) throws Exception {
        if (ctx == null) {
            throw new TaskPermanentException("RAG_DELETE 任务上下文不能为空");
        }
        JSONObject payload = parsePayload(ctx.payload());
        Long docId = resolveDocId(ctx, payload);
        Set<Long> chunkIds = new LinkedHashSet<>();

        JSONArray payloadIds = payload.getJSONArray("chunkIds");
        if (payloadIds != null) {
            for (int i = 0; i < payloadIds.size(); i++) {
                Long id = payloadIds.getLong(i);
                if (id != null && id > 0) {
                    chunkIds.add(id);
                }
            }
        }
        if (docId != null && docId > 0) {
            List<Long> dbIds = chunkMapper.selectAllChunkIdsByDocId(docId);
            if (dbIds != null) {
                chunkIds.addAll(dbIds);
            }
        }

        if (vectorStore.isEnabled() && !chunkIds.isEmpty()) {
            List<Long> idList = new ArrayList<>(chunkIds);
            Set<String> targetCollections = new LinkedHashSet<>();
            targetCollections.add(collectionManager.activeCollection());
            for (KnowsRagCollectionState state : collectionManager.listCollections()) {
                if (state != null && StrUtil.isNotBlank(state.getCollectionName())) {
                    targetCollections.add(state.getCollectionName());
                }
            }
            for (String collection : targetCollections) {
                try {
                    vectorStore.deleteByIds(collection, idList);
                } catch (RuntimeException e) {
                    throw new TaskRetryableException(
                            "Qdrant 删除向量点失败 collection=" + collection + ": " + e.getMessage(), e);
                }
            }
        }

        String sourceObjectKey = payload.getString("sourceObjectKey");
        if (StrUtil.isNotBlank(sourceObjectKey)) {
            sourceStorage.deleteQuietly(null, sourceObjectKey);
        }
        log.info("RAG 删除清理完成 docId={} deletedPoints={}", docId, chunkIds.size());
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
}
