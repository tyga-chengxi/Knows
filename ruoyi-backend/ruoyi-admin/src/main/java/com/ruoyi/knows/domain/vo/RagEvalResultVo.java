package com.ruoyi.knows.domain.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 检索评测结果 VO（覆盖旧版与 M2 全量离线评测指标、门禁判定及逐用例明细）。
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

    private BigDecimal recallAt5;
    private BigDecimal recallAt10;
    private BigDecimal mrrAt10;
    private BigDecimal ndcgAt10;
    private BigDecimal rerankDegradeRate;
    private BigDecimal noAnswerRejectRate;
    private BigDecimal leakRate;

    private String collectionName;
    private String embeddingModel;
    private boolean gatePassed;
    private List<String> gateFailures = new ArrayList<>();

    private BigDecimal avgMs;
    private int p95Ms;

    /** 落库后的报表ID（saveReport=false 时为 null） */
    private Long reportId;

    private List<CaseDetail> details = new ArrayList<>();

    /** 逐用例明细：便于人工定位未命中、越权或降级原因 */
    @Data
    public static class CaseDetail {
        private Long caseId;
        private String query;
        private String topic;
        private String caseType;
        private boolean hit;
        /** 命中位次（1-based；0=未命中） */
        private int rank;
        /** 判定方式：chunk_id / doc_id / id / keyword / no_answer / forbidden / chitchat / invalid */
        private String matchMode;
        /** Top1 标题（未命中时也能看出检索到了什么） */
        private String top1Title;
        /** 本次检索耗时（含重排） */
        private int elapsedMs;
        /** 是否发生重排/向量降级 */
        private boolean degraded;
        /** FORBIDDEN 用例是否发生越权泄漏 */
        private boolean leaked;
        /** NO_ANSWER/CHITCHAT 用例是否成功拒答/跳过 */
        private boolean rejected;
    }
}
