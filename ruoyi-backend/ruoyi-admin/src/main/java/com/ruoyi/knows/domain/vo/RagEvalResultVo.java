package com.ruoyi.knows.domain.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 检索评测结果 VO（指标 + 逐用例明细）
 *
 * 指标口径：
 *   hitAt1     Top1 是否命中
 *   recallAtN  TopN 内是否命中（召回率，主指标）
 *   mrr        命中位次倒数的平均（排序质量，越接近 1 越好）
 *   p95Ms      单次检索耗时 P95（含重排）
 *   caseInvalid 未标注期望的用例数（不参与指标计算，单独暴露以免虚高/虚低）
 *
 * @author ruoyi
 */
@Data
public class RagEvalResultVo {

    private int caseTotal;
    private int caseInvalid;
    private int topN;
    private int candidateLimit;
    private boolean useRerank;

    private BigDecimal hitAt1;
    private BigDecimal recallAtN;
    private BigDecimal mrr;
    private BigDecimal avgMs;
    private int p95Ms;

    /** 落库后的报表ID（saveReport=false 时为 null） */
    private Long reportId;

    private List<CaseDetail> details = new ArrayList<>();

    /** 逐用例明细：便于人工判断"未命中的是用例问题还是检索问题" */
    @Data
    public static class CaseDetail {
        private Long caseId;
        private String query;
        private String topic;
        private boolean hit;
        /** 命中位次（1-based；0=未命中） */
        private int rank;
        /** 判定方式：id（精确）/ keyword（弱标注）/ invalid（无标注） */
        private String matchMode;
        /** Top1 标题（未命中时也能看出检索到了什么） */
        private String top1Title;
        /** 本次检索耗时（含重排） */
        private int elapsedMs;
    }
}
