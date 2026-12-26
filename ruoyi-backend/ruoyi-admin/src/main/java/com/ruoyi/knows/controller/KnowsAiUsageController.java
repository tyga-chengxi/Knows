package com.ruoyi.knows.controller;

import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.knows.ai.budget.AiUsageLedgerService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * M2 AI 网关用量与成本台账查询控制器（仅管理员/知识库运营角色可访问）。
 */
@RestController
@RequestMapping("/knows/ai/usage")
public class KnowsAiUsageController extends BaseController {

    private final AiUsageLedgerService ledgerService;

    public KnowsAiUsageController(AiUsageLedgerService ledgerService) {
        this.ledgerService = ledgerService;
    }

    @PreAuthorize("@ss.hasPermi('knows:ai:usage:list')")
    @GetMapping("/summary")
    public AjaxResult summary(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return success(ledgerService.summarize(from, to));
    }
}
