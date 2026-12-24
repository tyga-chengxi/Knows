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
import com.ruoyi.knows.service.RagEvalService;
import com.ruoyi.knows.service.rag.HybridRetriever;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 检索评测实现
 *
 * 判定规则：TopN 结果中任意一条满足期望即算命中
 *   - 有 expectedKnowledgeId → 比对 knowledgeId（精确）
 *   - 否则有 expectedKeyword → 比对片段的 title/content 文本（弱标注）
 *   - 两者皆空 → INVALID，仅计数不参与指标（避免把"标不了"的用例算成未命中）
 *
 * 指标口径见 RagEvalResultVo。耗时统计口径 = retrieveMs + rerankMs（不含评测框架自身开销）。
 *
 * @author ruoyi
 */
@Slf4j
@Service
public class RagEvalServiceImpl implements RagEvalService {

    /** 单次评测最多用例数（防误操作把评测跑成压测） */
    private static final int MAX_CASES = 500;

    /** 逐用例明细落库上限（报表 detail_json 控制体量） */
    private static final int DETAIL_LIMIT = 200;

    /** MRR 计算中"未命中"的倒数贡献为 0 */
    private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP);

    private final KnowsRagEvalCaseMapper caseMapper;
    private final KnowsRagEvalReportMapper reportMapper;
    private final HybridRetriever retriever;

    public RagEvalServiceImpl(KnowsRagEvalCaseMapper caseMapper,
                              KnowsRagEvalReportMapper reportMapper,
                              HybridRetriever retriever) {
        this.caseMapper = caseMapper;
        this.reportMapper = reportMapper;
        this.retriever = retriever;
    }

    @Override
    public RagEvalResultVo run(int topN, Integer candidateLimit, boolean useRerank, boolean saveReport) {
        if (topN <= 0 || topN > 20) {
            throw new ServiceException("topN 须为 1~20");
        }
        int limit = candidateLimit == null ? retriever.defaultCandidateLimit() : candidateLimit;
        Long userId = SecurityUtils.getUserId();

        List<KnowsRagEvalCase> cases = caseMapper.selectList(new LambdaQueryWrapper<KnowsRagEvalCase>()
                .eq(KnowsRagEvalCase::getStatus, "0")
                .orderByAsc(KnowsRagEvalCase::getCaseId)
                .last("LIMIT " + MAX_CASES));
        if (cases.isEmpty()) {
            throw new ServiceException("评测集为空，请先执行评测集种子 SQL");
        }

        RagEvalResultVo vo = new RagEvalResultVo();
        vo.setTopN(topN);
        vo.setCandidateLimit(limit);
        vo.setUseRerank(useRerank);

        int valid = 0;
        int hit1 = 0;
        int hitN = 0;
        double mrrSum = 0;
        List<Integer> latencies = new ArrayList<>(cases.size());

        for (KnowsRagEvalCase c : cases) {
            RagEvalResultVo.CaseDetail detail = new RagEvalResultVo.CaseDetail();
            detail.setCaseId(c.getCaseId());
            detail.setQuery(c.getQueryText());
            detail.setTopic(c.getTopic());

            boolean hasId = c.getExpectedKnowledgeId() != null;
            boolean hasKeyword = StringUtils.isNotBlank(c.getExpectedKeyword());
            if (!hasId && !hasKeyword) {
                detail.setMatchMode("invalid");
                vo.getDetails().add(detail);
                continue;
            }

            long start = System.currentTimeMillis();
            HybridRetriever.RetrievalResult result = retriever.retrieve(
                    c.getQueryText(), userId, c.getCareerId(), limit, useRerank);
            int elapsed = (int) (System.currentTimeMillis() - start);
            detail.setElapsedMs(elapsed);
            latencies.add(elapsed);
            detail.setMatchMode(hasId ? "id" : "keyword");

            List<Map<String, Object>> items = result.items();
            if (!items.isEmpty()) {
                Object top1Title = items.get(0).get("title");
                detail.setTop1Title(top1Title == null ? null : String.valueOf(top1Title));
            }

            int rank = 0;
            for (int i = 0; i < items.size() && i < topN; i++) {
                if (matches(items.get(i), c, hasId)) {
                    rank = i + 1;
                    break;
                }
            }
            detail.setHit(rank > 0);
            detail.setRank(rank);

            valid++;
            if (rank == 1) {
                hit1++;
            }
            if (rank > 0) {
                hitN++;
                mrrSum += 1.0 / rank;
            }
            vo.getDetails().add(detail);
        }

        vo.setCaseInvalid(cases.size() - valid);
        vo.setCaseTotal(valid);
        if (valid > 0) {
            vo.setHitAt1(ratio(hit1, valid));
            vo.setRecallAtN(ratio(hitN, valid));
            vo.setMrr(BigDecimal.valueOf(mrrSum / valid).setScale(4, RoundingMode.HALF_UP));
        } else {
            vo.setHitAt1(ZERO);
            vo.setRecallAtN(ZERO);
            vo.setMrr(ZERO);
        }
        fillLatency(vo, latencies);

        if (saveReport) {
            KnowsRagEvalReport report = buildReport(vo, limit, useRerank);
            reportMapper.insert(report);
            vo.setReportId(report.getReportId());
        }
        log.info("[检索评测] 用例={} 无效={} hit@1={} recall@{}={} mrr={} avg={}ms p95={}ms rerank={} limit={}",
                valid, vo.getCaseInvalid(), vo.getHitAt1(), topN, vo.getRecallAtN(),
                vo.getMrr(), vo.getAvgMs(), vo.getP95Ms(), useRerank, limit);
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

    /** 命中判定：优先精确 id，其次弱标注关键词（标题或正文包含即算命中） */
    private boolean matches(Map<String, Object> item, KnowsRagEvalCase c, boolean hasId) {
        if (hasId) {
            Object id = item.get("knowledgeId");
            return id != null && String.valueOf(id).equals(String.valueOf(c.getExpectedKnowledgeId()));
        }
        String keyword = c.getExpectedKeyword();
        if (StringUtils.isBlank(keyword)) {
            return false;
        }
        return contains(item.get("title"), keyword) || contains(item.get("content"), keyword);
    }

    private boolean contains(Object text, String keyword) {
        return text != null && String.valueOf(text).contains(keyword);
    }

    /** 平均耗时 + 近似 P95（按升序取第 ceil(0.95N) 个） */
    private void fillLatency(RagEvalResultVo vo, List<Integer> latencies) {
        if (latencies.isEmpty()) {
            vo.setAvgMs(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
            vo.setP95Ms(0);
            return;
        }
        latencies.sort(Comparator.naturalOrder());
        long sum = 0;
        for (int v : latencies) {
            sum += v;
        }
        vo.setAvgMs(BigDecimal.valueOf((double) sum / latencies.size()).setScale(2, RoundingMode.HALF_UP));
        int idx = (int) Math.ceil(0.95 * latencies.size()) - 1;
        idx = Math.max(0, Math.min(latencies.size() - 1, idx));
        vo.setP95Ms(latencies.get(idx));
    }

    private BigDecimal ratio(int part, int total) {
        return BigDecimal.valueOf((double) part / total).setScale(4, RoundingMode.HALF_UP);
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
}
