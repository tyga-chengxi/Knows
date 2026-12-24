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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 混合召回 + 重排精排（原 KeywordRetriever 的演进实现）
 *
 * 链路：用户输入 → query 向量化 + 关键词抽取
 *       ① 候选窗口（有界）：关键词命中窗口 ∪ 最近入库窗口，窗口大小由 candidate-limit 控制
 *       ② 粗排：0.7 * 向量余弦(映射到[0,1]) + 0.3 * min(关键词原始分/20, 1)
 *       ③ 精排：粗排 topN 交 DashScope gte-rerank 重排，取 topK 注入 Prompt
 *
 * 有界候选窗口的必要性：
 *   旧实现用 selectList 拉取全部候选行（无 LIMIT、无 SQL 预筛），并把每行 longtext 全量载入内存，
 *   知识库增长后单次检索是 O(全表)，且内存与延迟不可控。现改为两个有界窗口的并集：
 *   词法相关（关键词命中，保证准确率）+ 最近入库（为「无词法重合但语义相近」保留召回通道，保证召回率）。
 *   小库下两窗口基本覆盖全表，行为与旧实现等价；大库下有明确上界。
 *
 * 兼容性保证：
 *   - 产出 map 结构不变（title/content/source/knowledgeId）
 *   - EmbeddingModel 缺失 → 纯关键词路（等价旧实现，功能不倒退）
 *   - 行无向量 → 向量分计 0，由关键词分兜底
 *   - 关键词为空集但向量可用 → 按向量相似度召回；无关键词命中时要求余弦 ≥ VEC_MIN_COS
 *   - 重排失败/未配置 → keep 粗排顺序
 *
 * @author 太馨元
 */
@Component
public class HybridRetriever {

    private static final Logger log = LoggerFactory.getLogger(HybridRetriever.class);

    /** 停用词 */
    private static final Set<String> STOP_WORDS = Set.of(
            "什么", "如何", "怎么", "为什么", "哪些", "请", "介绍", "一下",
            "面试", "中", "的", "了", "和", "与", "及", "是", "在", "有"
    );

    /** 召回 TopN */
    private static final int TOP_K = 3;
    /** 送入重排的粗排窗口大小 */
    private static final int RERANK_TOP_N = 20;
    /** 参与 SQL 关键词预筛的关键词个数上限（取最长的若干个，词越长越有选择性） */
    private static final int MAX_PREFILTER_KEYWORDS = 5;
    /** 向量分权重 */
    private static final double VEC_WEIGHT = 0.7;
    /** 关键词分权重 */
    private static final double KW_WEIGHT = 1.0 - VEC_WEIGHT;
    /** 关键词原始分归一化除数（得分超过则封顶为 1） */
    private static final double KW_NORM_DIVISOR = 20.0;
    /** 无关键词命中时，向量余弦低于该阈值不召回（防泛化提问塞弱相关文档） */
    private static final double VEC_MIN_COS = 0.30;

    private final KnowsKnowledgeMapper knowledgeMapper;
    private final KnowsKnowledgeVectorMapper vectorMapper;
    private final ObjectProvider<EmbeddingModel> embeddingProvider;
    private final DashScopeReranker reranker;

    /** 候选窗口上界（单次检索参与打分与向量加载的最大行数）；≤0 表示不限（仅评测对照实验用） */
    @Value("${knows.rag.candidate-limit:200}")
    private int candidateLimit;

    /** 是否启用重排精排（关闭则只走混合召回粗排） */
    @Value("${knows.rag.rerank-enabled:true}")
    private boolean rerankEnabled;

    public HybridRetriever(KnowsKnowledgeMapper knowledgeMapper,
                           KnowsKnowledgeVectorMapper vectorMapper,
                           ObjectProvider<EmbeddingModel> embeddingProvider,
                           DashScopeReranker reranker) {
        this.knowledgeMapper = knowledgeMapper;
        this.vectorMapper = vectorMapper;
        this.embeddingProvider = embeddingProvider;
        this.reranker = reranker;
    }

    /**
     * 检索结果：TopK 片段 + 分阶段耗时（耗时落库为指标，供评测与线上观测）
     *
     * @param items      注入 Prompt 的知识片段（结构：title/content/source/knowledgeId）
     * @param retrieveMs 候选加载 + 向量化 + 粗排耗时
     * @param rerankMs   重排耗时（未重排为 0）
     * @param reranked   本次是否真正走了重排（失败降级为 false）
     */
    public record RetrievalResult(List<Map<String, Object>> items, long retrieveMs, long rerankMs, boolean reranked) {

        /** 空结果（未检索，如闲聊轮次） */
        public static RetrievalResult empty() {
            return new RetrievalResult(List.of(), 0, 0, false);
        }
    }

    /** 生产路径：使用配置的候选窗口与重排开关 */
    public RetrievalResult retrieve(String userText, Long userId, Long careerId) {
        return retrieve(userText, userId, careerId, candidateLimit, rerankEnabled);
    }

    /** 配置的默认候选窗口（评测接口透出给前端展示，避免前端硬编码） */
    public int defaultCandidateLimit() {
        return candidateLimit;
    }

    /**
     * 检索（可覆盖候选窗口与重排开关）
     * 覆盖参数供评测接口做「改前/改后」对照实验：candidateLimit≤0 = 不限窗口（复现旧实现），
     * useRerank=false = 只走粗排。生产调用永远用上方默认重载。
     */
    public RetrievalResult retrieve(String userText, Long userId, Long careerId,
                                    int limit, boolean useRerank) {
        long start = System.currentTimeMillis();
        if (userText == null || userText.isBlank()) {
            return RetrievalResult.empty();
        }
        Set<String> keywords = extractKeywords(userText);

        // ① 候选窗口（有界）：关键词命中 ∪ 最近入库
        List<KnowsKnowledge> candidates = loadCandidates(userId, careerId, keywords, limit);
        if (candidates.isEmpty()) {
            return new RetrievalResult(List.of(), System.currentTimeMillis() - start, 0, false);
        }

        // ② query 向量（EmbeddingModel 缺失/失败 → queryVec 为 null，走纯关键词路）
        EmbeddingModel em = embeddingProvider.getIfAvailable();
        float[] queryVec = null;
        if (em != null) {
            try {
                queryVec = VectorCodec.normalize(em.embed(VectorCodec.truncate(userText)));
            } catch (Exception e) {
                log.warn("查询向量化失败，本次降级纯关键词: {}", e.getMessage());
            }
        }

        // ③ 批量载入候选行向量（一次 in 查询，避免逐行查）
        Map<Long, float[]> vecMap = (queryVec == null) ? Map.of() : loadVectorMap(candidates);

        // ④ 混合打分
        List<Scored> scored = new ArrayList<>();
        for (KnowsKnowledge k : candidates) {
            int kw = scoreKeywords(k, keywords, userId, careerId);
            boolean hasKw = kw > 0;

            // 写入端已单位化 ⇒ 点积即余弦，映射到 [0,1]
            double vec = 0;
            float[] rowVec = vecMap.get(k.getKnowledgeId());
            if (queryVec != null && rowVec != null) {
                vec = (dot(queryVec, rowVec) + 1.0) / 2.0;
            }

            double kwNorm = hasKw ? Math.min(kw / KW_NORM_DIVISOR, 1.0) : 0;
            double finalScore = VEC_WEIGHT * vec + KW_WEIGHT * kwNorm;

            // 信号判定：关键词命中必收；无关键词则要求向量相似度足够强
            if (!hasKw && (queryVec == null || vec < VEC_MIN_COS)) {
                continue;
            }
            if (finalScore <= 0) {
                continue;
            }
            scored.add(new Scored(k, finalScore));
        }
        if (scored.isEmpty()) {
            return new RetrievalResult(List.of(), System.currentTimeMillis() - start, 0, false);
        }

        // ⑤ 粗排降序
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        long retrieveMs = System.currentTimeMillis() - start;

        // ⑥ 精排（可选）：粗排 topN → gte-rerank → topK；失败/未启用则保持粗排顺序
        long rerankMs = 0;
        if (useRerank && scored.size() > TOP_K && reranker.isEnabled()) {
            int coarseN = Math.min(RERANK_TOP_N, scored.size());
            List<Scored> coarse = new ArrayList<>(scored.subList(0, coarseN));
            List<String> docs = new ArrayList<>(coarseN);
            for (Scored s : coarse) {
                docs.add(s.knowledge().getContent());
            }
            long rerankStart = System.currentTimeMillis();
            int[] order = reranker.rerank(userText, docs, TOP_K);
            rerankMs = System.currentTimeMillis() - rerankStart;
            if (order != null && order.length > 0) {
                List<Map<String, Object>> rerankedItems = new ArrayList<>(order.length);
                for (int idx : order) {
                    if (idx >= 0 && idx < coarse.size()) {
                        rerankedItems.add(toItem(coarse.get(idx).knowledge()));
                    }
                }
                if (!rerankedItems.isEmpty()) {
                    return new RetrievalResult(rerankedItems, retrieveMs, rerankMs, true);
                }
            }
        }

        // ⑦ 降级：粗排 TopK
        List<Map<String, Object>> items = new ArrayList<>(TOP_K);
        for (Scored s : scored.subList(0, Math.min(TOP_K, scored.size()))) {
            items.add(toItem(s.knowledge()));
        }
        return new RetrievalResult(items, retrieveMs, rerankMs, false);
    }

    // ------------------------------------------------------------------
    // 候选窗口
    // ------------------------------------------------------------------

    /**
     * 有界候选集 = 关键词命中窗口 ∪ 最近入库窗口（去重）
     * limit ≤ 0 表示不限窗口，直接全量拉取（仅评测对照用）
     */
    private List<KnowsKnowledge> loadCandidates(Long userId, Long careerId, Set<String> keywords, int limit) {
        if (limit <= 0) {
            return knowledgeMapper.selectList(applyScope(new LambdaQueryWrapper<>(), userId, careerId));
        }
        // 两个窗口各取一半，保证并集规模不超过 limit
        int windowLimit = Math.max(TOP_K, limit / 2);
        List<KnowsKnowledge> merged = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (KnowsKnowledge k : queryByKeywords(userId, careerId, keywords, windowLimit)) {
            if (seen.add(k.getKnowledgeId())) {
                merged.add(k);
            }
        }
        for (KnowsKnowledge k : queryRecent(userId, careerId, windowLimit)) {
            if (seen.add(k.getKnowledgeId())) {
                merged.add(k);
            }
        }
        return merged;
    }

    /** 窗口一：词法相关 —— 关键词在标题/正文/标签中命中（取最长的若干关键词，SQL 侧完成筛选） */
    private List<KnowsKnowledge> queryByKeywords(Long userId, Long careerId, Set<String> keywords, int limit) {
        List<String> usable = pickPrefilterKeywords(keywords);
        if (usable.isEmpty()) {
            return List.of();
        }
        LambdaQueryWrapper<KnowsKnowledge> wrapper = applyScope(new LambdaQueryWrapper<>(), userId, careerId);
        wrapper.and(k -> {
            for (int i = 0; i < usable.size(); i++) {
                String kw = usable.get(i);
                if (i == 0) {
                    k.like(KnowsKnowledge::getTitle, kw)
                            .or().like(KnowsKnowledge::getContent, kw)
                            .or().like(KnowsKnowledge::getTags, kw);
                } else {
                    k.or(o -> o.like(KnowsKnowledge::getTitle, kw)
                            .or().like(KnowsKnowledge::getContent, kw)
                            .or().like(KnowsKnowledge::getTags, kw));
                }
            }
        });
        wrapper.orderByDesc(KnowsKnowledge::getKnowledgeId).last("LIMIT " + limit);
        return knowledgeMapper.selectList(wrapper);
    }

    /** 窗口二：最近入库（为无语法重合但语义相近的知识保留召回通道） */
    private List<KnowsKnowledge> queryRecent(Long userId, Long careerId, int limit) {
        LambdaQueryWrapper<KnowsKnowledge> wrapper = applyScope(new LambdaQueryWrapper<>(), userId, careerId);
        wrapper.orderByDesc(KnowsKnowledge::getKnowledgeId).last("LIMIT " + limit);
        return knowledgeMapper.selectList(wrapper);
    }

    /**
     * 归属红线（公开 or 本人）+ 职业预收敛 + 启用态，直接作用于传入 wrapper 的顶层条件。
     * 与旧实现逐字一致（安全红线不可变更）：
     *   - career 预收敛：本人行不受职业过滤；公开行仅当「未挂职业 或 挂当前面试职业」才进候选
     *   - 禁止在 wrapper 顶层拼 .or()（会与 status 条件结合成错误优先级），故整体包在 and(...) 内
     */
    private LambdaQueryWrapper<KnowsKnowledge> applyScope(LambdaQueryWrapper<KnowsKnowledge> wrapper,
                                                          Long userId, Long careerId) {
        wrapper.and(w -> {
            if (careerId == null) {
                w.eq(KnowsKnowledge::getIsPublic, "1")
                        .or(o -> o.eq(KnowsKnowledge::getUserId, userId));
            } else {
                w.eq(KnowsKnowledge::getUserId, userId)
                        .or(o -> o.eq(KnowsKnowledge::getIsPublic, "1")
                                .and(c -> c.isNull(KnowsKnowledge::getCareerId)
                                        .or(e -> e.eq(KnowsKnowledge::getCareerId, careerId))));
            }
        }).eq(KnowsKnowledge::getStatus, "0");
        return wrapper;
    }

    /** 取用于 SQL 预筛的关键词：最长的若干个（越长的词选择性越强），并清理 LIKE 通配符 */
    private List<String> pickPrefilterKeywords(Set<String> keywords) {
        if (keywords == null || keywords.isEmpty()) {
            return List.of();
        }
        List<String> sorted = new ArrayList<>(keywords);
        sorted.sort(Comparator.comparingInt(String::length).reversed());
        LinkedHashSet<String> picked = new LinkedHashSet<>();
        for (String kw : sorted) {
            String cleaned = kw.replace("%", "").replace("_", "").trim();
            if (cleaned.isEmpty()) {
                continue;
            }
            picked.add(cleaned);
            if (picked.size() >= MAX_PREFILTER_KEYWORDS) {
                break;
            }
        }
        return new ArrayList<>(picked);
    }

    /** 批量载入候选行的向量 → Map<knowledgeId, float[]> */
    private Map<Long, float[]> loadVectorMap(List<KnowsKnowledge> all) {
        List<Long> ids = new ArrayList<>(all.size());
        for (KnowsKnowledge k : all) {
            ids.add(k.getKnowledgeId());
        }
        List<KnowsKnowledgeVector> rows = vectorMapper.selectList(new LambdaQueryWrapper<KnowsKnowledgeVector>()
                .in(KnowsKnowledgeVector::getKnowledgeId, ids));
        Map<Long, float[]> map = new HashMap<>(rows.size());
        for (KnowsKnowledgeVector r : rows) {
            float[] v = VectorCodec.toFloats(r.getEmbedding());
            if (v != null) {
                map.put(r.getKnowledgeId(), v);
            }
        }
        return map;
    }

    /** 输出行组装（正文截 200 字，与旧实现一致；AiServiceImpl 依赖 knowledgeId 记引用） */
    private Map<String, Object> toItem(KnowsKnowledge k) {
        Map<String, Object> item = new HashMap<>();
        item.put("title", k.getTitle());
        String content = k.getContent();
        item.put("content", content != null && content.length() > 200
                ? content.substring(0, 200) + "..."
                : content);
        item.put("source", k.getSource());
        item.put("knowledgeId", k.getKnowledgeId());
        return item;
    }

    private Set<String> extractKeywords(String text) {
        String[] tokens = text.split("[\\s，。！？、；：,.!?;:\\n]+");
        Set<String> keywords = new HashSet<>();
        for (String token : tokens) {
            String t = token.trim();
            if (t.isEmpty() || t.length() == 1) {
                continue;
            }
            if (STOP_WORDS.contains(t)) {
                continue;
            }
            keywords.add(t);
        }
        return keywords;
    }

    /** 关键词命中分（标题/正文/标签 + 归属/职业加权），与旧实现一致 */
    private int scoreKeywords(KnowsKnowledge k, Set<String> keywords, Long userId, Long careerId) {
        int score = 0;
        for (String kw : keywords) {
            if (k.getTitle() != null && k.getTitle().contains(kw)) {
                score += 5;
            }
            if (k.getContent() != null && k.getContent().contains(kw)) {
                score += 3;
            }
            if (k.getTags() != null && k.getTags().contains(kw)) {
                score += 3;
            }
        }
        // 归属加权：本人知识优先于公开
        if (userId != null && userId.equals(k.getUserId())) {
            score += 3;
        } else if ("1".equals(k.getIsPublic())) {
            score += 2;
        }
        // 职业加权：挂当前面试职业的知识优先
        if (careerId != null && k.getCareerId() != null && careerId.equals(k.getCareerId())) {
            score += 1;
        }
        return score;
    }

    /** 点积（两者均为单位向量 ⇒ 即余弦相似度） */
    private double dot(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) {
            return 0;
        }
        double s = 0;
        for (int i = 0; i < a.length; i++) {
            s += (double) a[i] * b[i];
        }
        return s;
    }

    private record Scored(KnowsKnowledge knowledge, double score) {
    }
}
