package com.ruoyi.knows.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.knows.domain.KnowsInterviewer;
import com.ruoyi.knows.service.KnowsInterviewerService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 面试官接口
 *
 * @author 太馨元
 */
@RestController
@RequestMapping("/knows/interviewer")
public class KnowsInterviewerController extends BaseController {

    private final KnowsInterviewerService interviewerService;

    public KnowsInterviewerController(KnowsInterviewerService interviewerService) {
        this.interviewerService = interviewerService;
    }

    /** 用户端可选面试官（三步向导第二步：按职业过滤，可不传全量） */
    @PreAuthorize("@ss.hasAnyPermi('knows:session:create,knows:resume:list,knows:knowledge:list,knows:interviewer:list,knows:prompt:list,knows:career:list')")
    @GetMapping("/available")
    public AjaxResult available(@RequestParam(required = false) Long careerId) {
        List<KnowsInterviewer> list = interviewerService.selectAvailableInterviewers(careerId);
        return success(list);
    }

    /** 管理端分页（MP 原生分页，手动构造 TableDataInfo） */
    @PreAuthorize("@ss.hasPermi('knows:interviewer:list')")
    @GetMapping("/list")
    public TableDataInfo list(@RequestParam(defaultValue = "1") Integer pageNum,
                              @RequestParam(defaultValue = "10") Integer pageSize,
                              KnowsInterviewer query) {
        IPage<KnowsInterviewer> page = interviewerService.pageInterviewers(pageNum, pageSize, query);
        TableDataInfo rsp = new TableDataInfo();
        rsp.setCode(HttpStatus.SUCCESS);
        rsp.setMsg("查询成功");
        rsp.setRows(page.getRecords());
        rsp.setTotal(page.getTotal());
        return rsp;
    }

    /** 详情 */
    @PreAuthorize("@ss.hasPermi('knows:interviewer:query')")
    @GetMapping("/{id}")
    public AjaxResult getInfo(@PathVariable Long id) {
        return success(interviewerService.selectInterviewerById(id));
    }

    /** 新增 */
    @Log(title = "面试官", businessType = BusinessType.INSERT)
    @PreAuthorize("@ss.hasPermi('knows:interviewer:add')")
    @PostMapping
    public AjaxResult add(@RequestBody KnowsInterviewer interviewer) {
        return toAjax(interviewerService.insertInterviewer(interviewer));
    }

    /** 编辑 */
    @Log(title = "面试官", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:interviewer:edit')")
    @PutMapping
    public AjaxResult edit(@RequestBody KnowsInterviewer interviewer) {
        return toAjax(interviewerService.updateInterviewer(interviewer));
    }

    /** 删除 */
    @Log(title = "面试官", businessType = BusinessType.DELETE)
    @PreAuthorize("@ss.hasPermi('knows:interviewer:remove')")
    @DeleteMapping("/{id}")
    public AjaxResult delete(@PathVariable Long id) {
        return toAjax(interviewerService.deleteInterviewerById(id));
    }

    /** 启停 */
    @Log(title = "面试官", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:interviewer:edit')")
    @PutMapping("/changeStatus")
    public AjaxResult changeStatus(@RequestBody KnowsInterviewer interviewer) {
        return toAjax(interviewerService.updateInterviewerStatus(interviewer));
    }
}
