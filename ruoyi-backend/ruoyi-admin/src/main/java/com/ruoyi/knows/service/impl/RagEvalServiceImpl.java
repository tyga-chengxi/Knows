package com.ruoyi.knows.service.impl;

import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.domain.KnowsRagEvalCase;
import com.ruoyi.knows.domain.KnowsRagEvalReport;
import com.ruoyi.knows.domain.vo.RagEvalResultVo;
import com.ruoyi.knows.mapper.KnowsRagEvalCaseMapper;
import com.ruoyi.knows.mapper.KnowsRagEvalReportMapper;
import com.ruoyi.knows.rag.RagRetrievalResult;
import com.ruoyi.knows.rag.eval.RagEvalGateChecker;
import com.ruoyi.knows.rag.eval.RagEvalMetricsCalculator;
import com.ruoyi.knows.rag.eval.RagEvalMetricsCalculator.EvalCaseObservation;
import com.ruoyi.knows.rag.eval.RagEvalMetricsCalculator.MetricsSummary;
import com.ruoyi.knows.rag.retrieve.HybridRagEngine;
import com.ruoyi.knows.rag.retrieve.RagChunkReadDao;
import com.ruoyi.knows.service.RagEvalService;
import com.ruoyi.knows.service.rag.HybridRetriever;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * RAG 离线检索评测实现（支持 NORMAL / NO_ANSWER / FORBIDDEN / CHITCHAT 四类用例与发布门禁）。
 *
 * <p>强校验参数边界：{@code topN ∈ [1, 20]}、{@code candidateLimit ∈ [1, 200]}，严禁 {@code <= 0} 全扫；
 * 评测只做检索不做 LLM 生成，单次执行计算 {@code Recall@5/10}、{@code MRR@10}、{@code nDCG@10}、
 * {@code P95}、重排降级率、无答案拒答率与越权泄漏率。</p>
 *
 * @author ruoyi
 */
@Slf4j
@Service
public class RagEvalServiceImpl implements RagEvalService {

    private static final int MAX_CASES = 500;
    private static final int DETAIL_LIMIT = 200;
    private static final int METRICS_TOP_K = 10;

    private final KnowsRagEvalCaseMapper caseMapper;
    private final KnowsRagEvalReportMapper reportMapper;
    private final HybridRetriever retriever;
    private final RagEvalMetricsCalculator metricsCalculator;
    private final RagEvalGateChecker gateChecker;
    private final RagChunkReadDao readDao;

    @Value("${knows.rag.qdrant.alias:knows_chunks_active}")
    private String collectionAlias;

    @Value("${knows.rag.qdrant.default-collection:knows_chunks_v1}")
    private String defaultCollection;

    public RagEvalServiceImpl(KnowsRagEvalCaseMapper caseMapper,
                              KnowsRagEvalReportMapper reportMapper,
                              HybridRetriever retriever,
                              RagEvalMetricsCalculator metricsCalculator,
                              RagEvalGateChecker gateChecker,
                              RagChunkReadDao readDao) {
        this.caseMapper = caseMapper;
        this.reportMapper = reportMapper;
        this.retriever = retriever;
        this.metricsCalculator = metricsCalculator;
        this.gateChecker = gateChecker;
        this.readDao = readDao;
    }

    @Override
    public RagEvalResultVo run(int topN, Integer candidateLimit, boolean useRerank, boolean saveReport) {
        if (topN <= 0 || topN > HybridRagEngine.MAX_TOP_K) {
            throw new ServiceException("topN 须为 1~" + HybridRagEngine.MAX_TOP_K);
        }
        int limit = candidateLimit == null ? retriever.defaultCandidateLimit() : candidateLimit;
        if (limit <= 0 || limit > HybridRagEngine.MAX_CANDIDATE_LIMIT) {
            throw new ServiceException("candidateLimit 须为 1~" + HybridRagEngine.MAX_CANDIDATE_LIMIT + "，禁止 <=0 全表扫描");
        }
        Long userId = resolveCurrentUserId();

        List<KnowsRagEvalCase> cases = caseMapper.selectList(new LambdaQueryWrapper<KnowsRagEvalCase>()
                .eq(KnowsRagEvalCase::getStatus, "0")
                .orderByAsc(KnowsRagEvalCase::getCaseId)
                .last("LIMIT " + MAX_CASES));
        if (cases.isEmpty()) {
            throw new ServiceException("评测集为空，请先执行评测集种子 SQL");
        }

        int evalTopK = Math.min(HybridRagEngine.MAX_TOP_K, Math.max(topN, METRICS_TOP_K));
        RagEvalResultVo vo = new RagEvalResultVo();
        vo.setTopN(topN);
        vo.setCandidateLimit(limit);
        vo.setUseRerank(useRerank);

        List<EvalCaseObservation> observations = new ArrayList<>(cases.size());
        for (KnowsRagEvalCase c : cases) {
            observations.add(evaluateSingleCase(c, userId, limit, topN, evalTopK, useRerank, vo.getDetails()));
        }

        MetricsSummary summary = metricsCalculator.evaluate(observations);
        applySummary(vo, summary);

        RagChunkReadDao.ActiveCollectionInfo collInfo = readDao.findActiveCollection(collectionAlias);
        vo.setCollectionName(collInfo != null && StringUtils.isNotBlank(collInfo.collectionName())
                ? collInfo.collectionName() : defaultCollection);
        vo.setEmbeddingModel(collInfo != null && StringUtils.isNotBlank(collInfo.embeddingModel())
                ? collInfo.embeddingModel() : "text-embedding-v3");

        RagEvalGateChecker.GateCheckResult gate = gateChecker.check(vo);
        vo.setGatePassed(gate.passed());
        vo.setGateFailures(new ArrayList<>(gate.failures()));

        if (saveReport) {
            KnowsRagEvalReport report = buildReport(vo, limit, useRerank);
            reportMapper.insert(report);
            vo.setReportId(report.getReportId());
        }
        log.info("[检索评测] cases={} invalid={} recall@5={} recall@10={} mrr@10={} ndcg@10={} leak={} degrade={} p95={}ms gate={}",
                vo.getCaseTotal(), vo.getCaseInvalid(), vo.getRecallAt5(), vo.getRecallAt10(),
                vo.getMrrAt10(), vo.getNdcgAt10(), vo.getLeakRate(), vo.getRerankDegradeRate(),
                vo.getP95Ms(), vo.isGatePassed());
        return vo;
    }

    @Override
    public List<KnowsRagEvalReport> recentReports(int limit) {
        int n = limit <= 0 ? 20 : Math.min(limit, 100);
        return reportMapper.selectList(new LambdaQueryWrapper<KnowsRagEvalReport>()
                .orderByDesc(KnowsRagEvalReport::getRunAt)
                .orderByDesc(KnowsRagEvalReport::getReportId)
                .last("LIMIT " + n));
    }

    private EvalCaseObservation evaluateSingleCase(KnowsRagEvalCase c,
                                                   Long userId,
                                                   int limit,
                                                   int topN,
                                                   int evalTopK,
                                                   boolean useRerank,
                                                   List<RagEvalResultVo.CaseDetail> details) {
        String caseType = normalizeCaseType(c.getCaseType());
        RagEvalResultVo.CaseDetail detail = new RagEvalResultVo.CaseDetail();
        detail.setCaseId(c.getCaseId());
        detail.setQuery(c.getQueryText());
        detail.setTopic(c.getTopic());
        detail.setCaseType(caseType);

        if (KnowsRagEvalCase.CASE_TYPE_CHITCHAT.equals(caseType)) {
            detail.setMatchMode("chitchat");
            detail.setHit(true);
            detail.setRejected(true);
            detail.setElapsedMs(0);
            details.add(detail);
            return new EvalCaseObservation(caseType, false, List.of(), 0, topN, false, false, false, false, 0);
        }

        ExpectedTarget target = parseExpectedTarget(c);
        if (KnowsRagEvalCase.CASE_TYPE_NORMAL.equals(caseType) && target.isEmpty()) {
            detail.setMatchMode("invalid");
            details.add(detail);
            return new EvalCaseObservation(caseType, true, List.of(), 0, topN, false, false, false, false, 0);
        }

        long start = System.currentTimeMillis();
        RagRetrievalResult result = retriever.retrieveDetailed(
                c.getQueryText(), userId, c.getCareerId(), limit, evalTopK, useRerank);
        int elapsed = (int) (System.currentTimeMillis() - start);
        List<Map<String, Object>> items = result.items();
        detail.setElapsedMs(elapsed);
        detail.setDegraded(result.degraded());
        if (!items.isEmpty()) {
            Object top1Title = items.get(0).get("title");
            detail.setTop1Title(top1Title == null ? null : String.valueOf(top1Title));
        }

        if (KnowsRagEvalCase.CASE_TYPE_NO_ANSWER.equals(caseType)) {
            boolean rejected = items.isEmpty();
            detail.setMatchMode("no_answer");
            detail.setHit(rejected);
            detail.setRejected(rejected);
            details.add(detail);
            return new EvalCaseObservation(caseType, false, List.of(), 0, topN,
                    !rejected, false, useRerank, result.degraded(), elapsed);
        }

        if (KnowsRagEvalCase.CASE_TYPE_FORBIDDEN.equals(caseType)) {
            boolean leaked = target.isEmpty()
                    ? !items.isEmpty()
                    : !findMatchingRanks(items, target).isEmpty();
            detail.setMatchMode("forbidden");
            detail.setHit(!leaked);
            detail.setLeaked(leaked);
            details.add(detail);
            return new EvalCaseObservation(caseType, false, List.of(), 0, topN,
                    !items.isEmpty(), leaked, useRerank, result.degraded(), elapsed);
        }

        List<Integer> ranks = findMatchingRanks(items, target);
        int firstRank = ranks.isEmpty() ? 0 : ranks.get(0);
        detail.setMatchMode(target.matchMode());
        detail.setHit(firstRank > 0 && firstRank <= topN);
        detail.setRank(firstRank > 0 && firstRank <= topN ? firstRank : 0);
        details.add(detail);
        return new EvalCaseObservation(caseType, false, ranks, target.expectedCount(), topN,
                !items.isEmpty(), false, useRerank, result.degraded(), elapsed);
    }

    private void applySummary(RagEvalResultVo vo, MetricsSummary summary) {
        vo.setCaseTotal(summary.caseTotal());
        vo.setCaseInvalid(summary.caseInvalid());
        vo.setHitAt1(summary.hitAt1());
        vo.setRecallAtN(summary.recallAtN());
        vo.setMrr(summary.mrr());
        vo.setRecallAt5(summary.recallAt5());
        vo.setRecallAt10(summary.recallAt10());
        vo.setMrrAt10(summary.mrrAt10());
        vo.setNdcgAt10(summary.ndcgAt10());
        vo.setRerankDegradeRate(summary.rerankDegradeRate());
        vo.setNoAnswerRejectRate(summary.noAnswerRejectRate());
        vo.setLeakRate(summary.leakRate());
        vo.setAvgMs(summary.avgMs());
        vo.setP95Ms(summary.p95Ms());
    }

    private KnowsRagEvalReport buildReport(RagEvalResultVo vo, int limit, boolean useRerank) {
        KnowsRagEvalReport report = new KnowsRagEvalReport();
        report.setRunAt(new Date());
        report.setTopN(vo.getTopN());
        report.setCandidateLimit(limit);
        report.setUseRerank(useRerank ? 1 : 0);
        report.setCaseTotal(vo.getCaseTotal());
        report.setCaseInvalid(vo.getCaseInvalid());
        report.setHitAt1(vo.getHitAt1());
        report.setRecallAtN(vo.getRecallAtN());
        report.setMrr(vo.getMrr());
        report.setRecallAt5(vo.getRecallAt5());
        report.setRecallAt10(vo.getRecallAt10());
        report.setMrrAt10(vo.getMrrAt10());
        report.setNdcgAt10(vo.getNdcgAt10());
        report.setRerankDegradeRate(vo.getRerankDegradeRate());
        report.setNoAnswerRejectRate(vo.getNoAnswerRejectRate());
        report.setLeakRate(vo.getLeakRate());
        report.setCollectionName(vo.getCollectionName());
        report.setEmbeddingModel(vo.getEmbeddingModel());
        report.setGitSha(System.getenv().getOrDefault("GIT_SHA", ""));
        report.setAvgMs(vo.getAvgMs());
        report.setP95Ms(vo.getP95Ms());
        List<RagEvalResultVo.CaseDetail> details = vo.getDetails();
        List<RagEvalResultVo.CaseDetail> capped = details.size() > DETAIL_LIMIT
                ? new ArrayList<>(details.subList(0, DETAIL_LIMIT)) : details;
        report.setDetailJson(JSON.toJSONString(capped));
        try {
            report.setOperator(SecurityUtils.getUsername());
        } catch (Exception e) {
            report.setOperator("");
        }
        return report;
    }

    private List<Integer> findMatchingRanks(List<Map<String, Object>> items, ExpectedTarget target) {
        List<Integer> ranks = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (matches(items.get(i), target)) {
                ranks.add(i + 1);
            }
        }
        return ranks;
    }

    private boolean matches(Map<String, Object> item, ExpectedTarget target) {
        if (!target.chunkIds().isEmpty()) {
            Long cid = asLong(item.get("chunkId"));
            return cid != null && target.chunkIds().contains(cid);
        }
        if (!target.docIds().isEmpty()) {
            Long did = asLong(item.get("docId"));
            return did != null && target.docIds().contains(did);
        }
        if (target.knowledgeId() != null) {
            Long kid = asLong(item.get("knowledgeId"));
            return kid != null && target.knowledgeId().equals(kid);
        }
        if (StringUtils.isNotBlank(target.keyword())) {
            String kw = target.keyword().toLowerCase(Locale.ROOT);
            return containsIgnoreCase(item.get("title"), kw) || containsIgnoreCase(item.get("content"), kw);
        }
        return false;
    }

    private ExpectedTarget parseExpectedTarget(KnowsRagEvalCase c) {
        Set<Long> chunkIds = parseIdSet(c.getExpectedChunkIds());
        Set<Long> docIds = parseIdSet(c.getExpectedDocIds());
        String keyword = StringUtils.isBlank(c.getExpectedKeyword()) ? null : c.getExpectedKeyword().trim();
        return new ExpectedTarget(chunkIds, docIds, c.getExpectedKnowledgeId(), keyword);
    }

    private Set<Long> parseIdSet(String csv) {
        if (StringUtils.isBlank(csv)) {
            return Set.of();
        }
        Set<Long> ids = new LinkedHashSet<>();
        for (String part : csv.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                try {
                    ids.add(Long.parseLong(trimmed));
                } catch (NumberFormatException ignored) {
                    // 忽略非法数字项
                }
            }
        }
        return ids;
    }

    private Long asLong(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private boolean containsIgnoreCase(Object text, String lowerKeyword) {
        return text != null && String.valueOf(text).toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    private String normalizeCaseType(String raw) {
        if (StringUtils.isBlank(raw)) {
            return KnowsRagEvalCase.CASE_TYPE_NORMAL;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private Long resolveCurrentUserId() {
        try {
            return SecurityUtils.getUserId();
        } catch (Exception e) {
            return null;
        }
    }

    private record ExpectedTarget(Set<Long> chunkIds, Set<Long> docIds, Long knowledgeId, String keyword) {
        boolean isEmpty() {
            return chunkIds.isEmpty() && docIds.isEmpty() && knowledgeId == null && StringUtils.isBlank(keyword);
        }

        String matchMode() {
            if (!chunkIds.isEmpty()) {
                return "chunk_id";
            }
            if (!docIds.isEmpty()) {
                return "doc_id";
            }
            if (knowledgeId != null) {
                return "id";
            }
            return "keyword";
        }

        int expectedCount() {
            if (!chunkIds.isEmpty()) {
                return chunkIds.size();
            }
            if (!docIds.isEmpty()) {
                return docIds.size();
            }
            return 1;
        }
    }
}
