package com.ruoyi.knows.controller;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.knows.domain.KnowsRagEvalReport;
import com.ruoyi.knows.service.RagEvalService;
import com.ruoyi.knows.service.rag.HybridRetriever;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 检索评测 Controller（运维入口）
 *
 * 与「知识向量重建」同属知识库运维动作：只检索不生成，一次全量评测是秒级、零生成成本。
 * 用途：改动检索链路（候选窗口/权重/重排）后跑一次，与历史报表对比，确认是正收益再上线。
 *
 * @author ruoyi
 */
@RestController
@RequestMapping("/knows/rag")
public class KnowsRagEvalController extends BaseController {

    private final RagEvalService evalService;
    private final HybridRetriever retriever;

    public KnowsRagEvalController(RagEvalService evalService, HybridRetriever retriever) {
        this.evalService = evalService;
        this.retriever = retriever;
    }

    /**
     * 运行全量检索评测
     * body: { topN?:3, candidateLimit?:200, useRerank?:true, saveReport?:true }
     *   candidateLimit ≤ 0 表示不限窗口（复现改造前行为，用于基线对照）
     */
    @Log(title = "检索评测", businessType = BusinessType.OTHER)
    @PreAuthorize("@ss.hasPermi('knows:rag:eval')")
    @PostMapping("/eval")
    public AjaxResult eval(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> req = body == null ? Map.of() : body;
        int topN = intValue(req.get("topN"), 3);
        Integer candidateLimit = req.get("candidateLimit") == null
                ? null : intValue(req.get("candidateLimit"), 0);
        boolean useRerank = boolValue(req.get("useRerank"), true);
        boolean saveReport = boolValue(req.get("saveReport"), true);
        return success(evalService.run(topN, candidateLimit, useRerank, saveReport));
    }

    /** 评测配置（前端展示默认值，避免前端硬编码候选窗口） */
    @PreAuthorize("@ss.hasPermi('knows:rag:eval')")
    @GetMapping("/eval/config")
    public AjaxResult config() {
        Map<String, Object> data = new HashMap<>();
        data.put("candidateLimit", retriever.defaultCandidateLimit());
        return success(data);
    }

    /** 历史评测报表 */
    @PreAuthorize("@ss.hasPermi('knows:rag:report')")
    @GetMapping("/reports")
    public AjaxResult reports(@RequestParam(defaultValue = "20") Integer limit) {
        List<KnowsRagEvalReport> list = evalService.recentReports(limit);
        return success(list);
    }

    private int intValue(Object val, int defaultValue) {
        if (val == null) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(String.valueOf(val).trim());
        } catch (NumberFormatException e) {
            return defaultValue;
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
