package com.ruoyi.knows.controller;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.domain.KnowsRagEvalReport;
import com.ruoyi.knows.rag.eval.RagEvalGateChecker;
import com.ruoyi.knows.rag.eval.RagEvalGateChecker.GateCheckResult;
import com.ruoyi.knows.rag.eval.RagEvalGateChecker.GateThresholds;
import com.ruoyi.knows.rag.retrieve.HybridRagEngine;
import com.ruoyi.knows.ratelimit.KnowsRateLimit;
import com.ruoyi.knows.ratelimit.RateLimitDimension;
import com.ruoyi.knows.service.RagEvalService;
import com.ruoyi.knows.service.rag.HybridRetriever;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 检索评测与门禁 Controller（运维入口）。
 *
 * <p>强校验参数边界：拒绝 {@code candidateLimit <= 0} 或超过 {@value HybridRagEngine#MAX_CANDIDATE_LIMIT}、
 * 拒绝越界 {@code topN}（1~{@value HybridRagEngine#MAX_TOP_K}）。所有映射方法均配既有 {@code @PreAuthorize}。</p>
 *
 * @author ruoyi
 */
@RestController
@RequestMapping("/knows/rag")
public class KnowsRagEvalController extends BaseController {

    private final RagEvalService evalService;
    private final HybridRetriever retriever;
    private final HybridRagEngine ragEngine;
    private final RagEvalGateChecker gateChecker;

    public KnowsRagEvalController(RagEvalService evalService,
                                  HybridRetriever retriever,
                                  HybridRagEngine ragEngine,
                                  RagEvalGateChecker gateChecker) {
        this.evalService = evalService;
        this.retriever = retriever;
        this.ragEngine = ragEngine;
        this.gateChecker = gateChecker;
    }

    /**
     * 运行全量检索评测（支持 NORMAL / NO_ANSWER / FORBIDDEN / CHITCHAT 四类用例）。
     * body: { topN?:3, candidateLimit?:200, useRerank?:true, saveReport?:true }
     */
    @KnowsRateLimit(rule = "rag", dimension = RateLimitDimension.GLOBAL, windowSeconds = 60, maxRequests = 5)
    @Log(title = "检索评测", businessType = BusinessType.OTHER)
    @PreAuthorize("@ss.hasPermi('knows:rag:eval')")
    @PostMapping("/eval")
    public AjaxResult eval(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> req = body == null ? Map.of() : body;
        int topN = parseRequiredInt(req.get("topN"), 3, "topN");
        if (topN <= 0 || topN > HybridRagEngine.MAX_TOP_K) {
            throw new ServiceException("topN 须为 1~" + HybridRagEngine.MAX_TOP_K);
        }
        Integer candidateLimit = null;
        if (req.containsKey("candidateLimit") && req.get("candidateLimit") != null) {
            candidateLimit = parseRequiredInt(req.get("candidateLimit"), 0, "candidateLimit");
            if (candidateLimit <= 0 || candidateLimit > HybridRagEngine.MAX_CANDIDATE_LIMIT) {
                throw new ServiceException("candidateLimit 须为 1~" + HybridRagEngine.MAX_CANDIDATE_LIMIT + "，禁止 <=0 全表扫描");
            }
        }
        boolean useRerank = boolValue(req.get("useRerank"), true);
        boolean saveReport = boolValue(req.get("saveReport"), true);
        return success(evalService.run(topN, candidateLimit, useRerank, saveReport));
    }

    /** 评测配置（透出默认值与硬上限，避免调用方硬编码） */
    @PreAuthorize("@ss.hasPermi('knows:rag:eval')")
    @GetMapping("/eval/config")
    public AjaxResult config() {
        Map<String, Object> data = new HashMap<>();
        data.put("candidateLimit", retriever.defaultCandidateLimit());
        data.put("maxCandidateLimit", HybridRagEngine.MAX_CANDIDATE_LIMIT);
        data.put("maxTopK", HybridRagEngine.MAX_TOP_K);
        data.put("denseMinCosine", ragEngine.defaultMinCosine());
        data.put("rrfK", ragEngine.rrfK());
        return success(data);
    }

    /** 历史评测报表 */
    @PreAuthorize("@ss.hasPermi('knows:rag:report')")
    @GetMapping("/reports")
    public AjaxResult reports(@RequestParam(defaultValue = "20") Integer limit) {
        List<KnowsRagEvalReport> list = evalService.recentReports(limit);
        return success(list);
    }

    /** 离线评测发布门禁校验（校验 Recall@10 >= 0.85、leakRate == 0、p95 <= 1500ms 及可选基线提升） */
    @KnowsRateLimit(rule = "rag", dimension = RateLimitDimension.USER, windowSeconds = 60, maxRequests = 20)
    @PreAuthorize("@ss.hasPermi('knows:rag:report')")
    @PostMapping("/eval/gate")
    public AjaxResult gateCheck(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> req = body == null ? Map.of() : body;
        Long reportId = optionalLong(req.get("reportId"));
        Long baselineReportId = optionalLong(req.get("baselineReportId"));

        List<KnowsRagEvalReport> recent = evalService.recentReports(100);
        KnowsRagEvalReport target = findReport(recent, reportId, true);
        if (target == null) {
            throw new ServiceException("未找到可校验的评测报表");
        }
        KnowsRagEvalReport baseline = baselineReportId == null ? null : findReport(recent, baselineReportId, false);
        GateThresholds thresholds = buildThresholds(req);
        GateCheckResult result = gateChecker.check(target, baseline, thresholds);

        Map<String, Object> data = new HashMap<>();
        data.put("reportId", target.getReportId());
        data.put("baselineReportId", baseline == null ? null : baseline.getReportId());
        data.put("passed", result.passed());
        data.put("failures", result.failures());
        return success(data);
    }

    private KnowsRagEvalReport findReport(List<KnowsRagEvalReport> recent, Long reportId, boolean fallbackLatest) {
        if (recent == null || recent.isEmpty()) {
            return null;
        }
        if (reportId == null) {
            return fallbackLatest ? recent.get(0) : null;
        }
        for (KnowsRagEvalReport r : recent) {
            if (reportId.equals(r.getReportId())) {
                return r;
            }
        }
        return null;
    }

    private GateThresholds buildThresholds(Map<String, Object> req) {
        BigDecimal minRecall = optionalDecimal(req.get("minRecallAt10"), RagEvalGateChecker.DEFAULT_MIN_RECALL_AT_10);
        int maxP95 = req.containsKey("maxP95Ms") && req.get("maxP95Ms") != null
                ? parseRequiredInt(req.get("maxP95Ms"), RagEvalGateChecker.DEFAULT_MAX_P95_MS, "maxP95Ms")
                : RagEvalGateChecker.DEFAULT_MAX_P95_MS;
        if (maxP95 <= 0) {
            throw new ServiceException("maxP95Ms 必须大于 0");
        }
        BigDecimal minUplift = optionalDecimal(req.get("minBaselineUpliftRatio"),
                RagEvalGateChecker.DEFAULT_MIN_BASELINE_UPLIFT);
        return new GateThresholds(minRecall, RagEvalGateChecker.DEFAULT_MAX_LEAK_RATE, maxP95, minUplift);
    }

    private int parseRequiredInt(Object val, int defaultValue, String fieldName) {
        if (val == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(String.valueOf(val).trim());
        } catch (NumberFormatException e) {
            throw new ServiceException(fieldName + " 必须为整数");
        }
    }

    private Long optionalLong(Object val) {
        if (val == null || String.valueOf(val).isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(val).trim());
        } catch (NumberFormatException e) {
            throw new ServiceException("报表 ID 格式非法");
        }
    }

    private BigDecimal optionalDecimal(Object val, BigDecimal defaultValue) {
        if (val == null || String.valueOf(val).isBlank()) {
            return defaultValue;
        }
        try {
            return new BigDecimal(String.valueOf(val).trim());
        } catch (NumberFormatException e) {
            throw new ServiceException("阈值格式非法");
        }
    }

    private boolean boolValue(Object val, boolean defaultValue) {
        if (val == null) {
            return defaultValue;
        }
        String s = String.valueOf(val).trim();
        return "true".equalsIgnoreCase(s) || "1".equals(s);
    }
}
