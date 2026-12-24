package com.ruoyi.knows.controller;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.knows.service.IKnowsWeeklyReportService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 我的周报 Controller
 *
 * 周报由定时任务在周末自动生成并邮件推送，这里提供站内查看与手动重生成
 * （重生成走独立发信键，不会被"本周已发"的去重挡住）。
 *
 * @author ruoyi
 */
@RestController
@RequestMapping("/knows/report")
public class KnowsWeeklyReportController extends BaseController {

    private final IKnowsWeeklyReportService weeklyReportService;

    public KnowsWeeklyReportController(IKnowsWeeklyReportService weeklyReportService) {
        this.weeklyReportService = weeklyReportService;
    }

    /** 我的周报列表（按周倒序） */
    @PreAuthorize("@ss.hasPermi('knows:report:list')")
    @GetMapping("/list")
    public AjaxResult list(@RequestParam(defaultValue = "20") Integer limit) {
        return success(weeklyReportService.listMine(SecurityUtils.getUserId(), limit));
    }

    /** 周报详情（含 Markdown 报告与本周统计快照） */
    @PreAuthorize("@ss.hasPermi('knows:report:query')")
    @GetMapping("/detail/{reportId}")
    public AjaxResult detail(@PathVariable Long reportId) {
        return success(weeklyReportService.getMine(SecurityUtils.getUserId(), reportId));
    }

    /** 重新生成并重发（用于生成失败或想按最新数据刷新） */
    @Log(title = "我的周报", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:report:regenerate')")
    @PostMapping("/regenerate/{reportId}")
    public AjaxResult regenerate(@PathVariable Long reportId) {
        weeklyReportService.regenerate(reportId);
        return success("已重新生成，如已配置邮件通道将同步重发");
    }
}
