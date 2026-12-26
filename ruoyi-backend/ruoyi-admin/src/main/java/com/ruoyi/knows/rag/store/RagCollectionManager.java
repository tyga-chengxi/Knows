package com.ruoyi.knows.rag.store;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ruoyi.knows.config.KnowsRagConfig;
import com.ruoyi.knows.domain.KnowsRagCollectionState;
import com.ruoyi.knows.mapper.KnowsRagCollectionStateMapper;
import com.ruoyi.knows.rag.VectorStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Date;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * M2 Qdrant 集合版本与别名管理器（管理 {@code knows_rag_collection_state}）。
 *
 * <p>支持首次自动初始化默认集合、重建时递增版本号创建新集合、核对通过后
 * 原子切换 alias，并保留旧集合记录作为回滚窗口。</p>
 */
@Component
public class RagCollectionManager {

    private static final Logger log = LoggerFactory.getLogger(RagCollectionManager.class);
    private static final Pattern VERSION_SUFFIX = Pattern.compile("^(.*_v)(\\d+)$");
    private static final String DISTANCE_COSINE = "Cosine";

    private final KnowsRagCollectionStateMapper stateMapper;
    private final VectorStore vectorStore;
    private final KnowsRagConfig ragConfig;
    private final TransactionTemplate transactionTemplate;

    public RagCollectionManager(KnowsRagCollectionStateMapper stateMapper,
                                VectorStore vectorStore,
                                KnowsRagConfig ragConfig,
                                PlatformTransactionManager transactionManager) {
        this.stateMapper = stateMapper;
        this.vectorStore = vectorStore;
        this.ragConfig = ragConfig;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    public String activeAlias() {
        return ragConfig.resolvedAlias();
    }

    /** 查询当前激活集合名；若状态表为空（如新库/测试清理后）自动幂等初始化默认集合 */
    public String activeCollection() {
        String alias = activeAlias();
        KnowsRagCollectionState active = stateMapper.selectOne(
                new LambdaQueryWrapper<KnowsRagCollectionState>()
                        .eq(KnowsRagCollectionState::getAliasName, alias)
                        .eq(KnowsRagCollectionState::getIsActive, 1)
                        .orderByDesc(KnowsRagCollectionState::getUpdateTime)
                        .last("LIMIT 1"));
        if (active != null && active.getCollectionName() != null && !active.getCollectionName().isBlank()) {
            return active.getCollectionName();
        }
        String defaultColl = ragConfig.resolvedDefaultCollection();
        KnowsRagCollectionState seed = new KnowsRagCollectionState();
        seed.setCollectionName(defaultColl);
        seed.setAliasName(alias);
        seed.setEmbeddingModel(ragConfig.resolvedEmbeddingModel());
        seed.setVectorDim(ragConfig.resolvedVectorDim());
        seed.setDistanceMetric(DISTANCE_COSINE);
        seed.setIsActive(1);
        seed.setPointCount(0L);
        stateMapper.insertIgnore(seed);
        return defaultColl;
    }

    /** 确保当前激活物理集合及别名在向量库中就绪 */
    public String ensureActiveCollectionReady() {
        String coll = activeCollection();
        if (vectorStore.isEnabled()) {
            vectorStore.ensureCollection(coll, ragConfig.resolvedVectorDim());
            vectorStore.switchAlias(activeAlias(), coll);
        }
        return coll;
    }

    /** 为全量重建分配新版本集合并幂等建库（初始 is_active=0，待校验通过再切流） */
    public KnowsRagCollectionState prepareNextCollection(String embeddingModel, int vectorDim) {
        String alias = activeAlias();
        String model = (embeddingModel == null || embeddingModel.isBlank())
                ? ragConfig.resolvedEmbeddingModel() : embeddingModel.trim();
        int dim = vectorDim > 0 ? vectorDim : ragConfig.resolvedVectorDim();

        List<KnowsRagCollectionState> existing = listCollections();
        String nextName = deriveNextCollectionName(ragConfig.resolvedDefaultCollection(), existing);

        KnowsRagCollectionState state = new KnowsRagCollectionState();
        state.setCollectionName(nextName);
        state.setAliasName(alias);
        state.setEmbeddingModel(model);
        state.setVectorDim(dim);
        state.setDistanceMetric(DISTANCE_COSINE);
        state.setIsActive(0);
        state.setPointCount(0L);
        stateMapper.insertIgnore(state);

        if (vectorStore.isEnabled()) {
            vectorStore.ensureCollection(nextName, dim);
        }
        log.info("已准备新版本 RAG 集合 collection={} alias={} model={} dim={}", nextName, alias, model, dim);
        return stateMapper.selectById(nextName);
    }

    /** 原子切换 Qdrant alias 并在事务内更新激活标记（保留旧集合行作回滚窗口） */
    public void activate(String collectionName, long pointCount) {
        if (collectionName == null || collectionName.isBlank()) {
            throw new IllegalArgumentException("collectionName 不能为空");
        }
        String alias = activeAlias();
        if (vectorStore.isEnabled()) {
            vectorStore.switchAlias(alias, collectionName);
        }
        Date now = new Date();
        transactionTemplate.executeWithoutResult(status -> {
            KnowsRagCollectionState exists = stateMapper.selectById(collectionName);
            if (exists == null) {
                KnowsRagCollectionState seed = new KnowsRagCollectionState();
                seed.setCollectionName(collectionName);
                seed.setAliasName(alias);
                seed.setEmbeddingModel(ragConfig.resolvedEmbeddingModel());
                seed.setVectorDim(ragConfig.resolvedVectorDim());
                seed.setDistanceMetric(DISTANCE_COSINE);
                seed.setIsActive(0);
                seed.setPointCount(Math.max(0L, pointCount));
                stateMapper.insertIgnore(seed);
            }
            stateMapper.update(null, new LambdaUpdateWrapper<KnowsRagCollectionState>()
                    .eq(KnowsRagCollectionState::getAliasName, alias)
                    .eq(KnowsRagCollectionState::getIsActive, 1)
                    .set(KnowsRagCollectionState::getIsActive, 0)
                    .set(KnowsRagCollectionState::getUpdateTime, now));
            stateMapper.update(null, new LambdaUpdateWrapper<KnowsRagCollectionState>()
                    .eq(KnowsRagCollectionState::getCollectionName, collectionName)
                    .set(KnowsRagCollectionState::getIsActive, 1)
                    .set(KnowsRagCollectionState::getPointCount, Math.max(0L, pointCount))
                    .set(KnowsRagCollectionState::getSwitchedAt, now)
                    .set(KnowsRagCollectionState::getUpdateTime, now));
        });
        log.info("RAG 集合状态已切换激活 alias={} collection={} pointCount={}", alias, collectionName, pointCount);
    }

    /** 更新集合最近对账点数 */
    public void updatePointCount(String collectionName, long pointCount) {
        if (collectionName == null || collectionName.isBlank()) {
            return;
        }
        stateMapper.update(null, new LambdaUpdateWrapper<KnowsRagCollectionState>()
                .eq(KnowsRagCollectionState::getCollectionName, collectionName)
                .set(KnowsRagCollectionState::getPointCount, Math.max(0L, pointCount))
                .set(KnowsRagCollectionState::getUpdateTime, new Date()));
    }

    /** 列出当前别名下的全部版本集合 */
    public List<KnowsRagCollectionState> listCollections() {
        return stateMapper.selectList(new LambdaQueryWrapper<KnowsRagCollectionState>()
                .eq(KnowsRagCollectionState::getAliasName, activeAlias())
                .orderByDesc(KnowsRagCollectionState::getIsActive)
                .orderByDesc(KnowsRagCollectionState::getUpdateTime));
    }

    /** 按既有最大版本号递增生成下一个集合名（纯函数便于测试） */
    public static String deriveNextCollectionName(String defaultName, List<KnowsRagCollectionState> existing) {
        String prefix = "knows_chunks_v";
        int maxVersion = 0;
        if (defaultName != null && !defaultName.isBlank()) {
            Matcher defMatcher = VERSION_SUFFIX.matcher(defaultName.trim());
            if (defMatcher.matches()) {
                prefix = defMatcher.group(1);
                maxVersion = Math.max(maxVersion, Integer.parseInt(defMatcher.group(2)));
            } else {
                prefix = defaultName.trim() + "_v";
            }
        }
        if (existing != null) {
            for (KnowsRagCollectionState item : existing) {
                if (item == null || item.getCollectionName() == null) {
                    continue;
                }
                Matcher m = VERSION_SUFFIX.matcher(item.getCollectionName().trim());
                if (m.matches() && prefix.equals(m.group(1))) {
                    maxVersion = Math.max(maxVersion, Integer.parseInt(m.group(2)));
                }
            }
        }
        return prefix + (maxVersion + 1);
    }
}
