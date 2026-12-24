package com.ruoyi.knows.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.utils.DateUtils;
import com.ruoyi.common.utils.poi.ExcelUtil;
import com.ruoyi.knows.domain.KnowsJobApplication;
import com.ruoyi.knows.service.IKnowsJobApplicationService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 秋招投递日志 Controller
 *
 * 状态时间线：新增记录自动写创建事件、状态变更自动写流转事件、可手动补记进度备注。
 * 统计看板：漏斗/渠道/近6月投递量/待跟进（字典键值由前端映射文案）。
 *
 * @author ruoyi
 */
@RestController
@RequestMapping("/knows/application")
public class KnowsJobApplicationController extends BaseController {

    private final IKnowsJobApplicationService applicationService;

    public KnowsJobApplicationController(IKnowsJobApplicationService applicationService) {
        this.applicationService = applicationService;
    }

    /** ① 分页列表（公司/岗位/状态/渠道/投递日期区间） */
    @PreAuthorize("@ss.hasPermi('knows:application:list')")
    @GetMapping("/list")
    public TableDataInfo list(KnowsJobApplication query,
                              @RequestParam(defaultValue = "1") Integer pageNum,
                              @RequestParam(defaultValue = "10") Integer pageSize,
                              @RequestParam(required = false) String beginDate,
                              @RequestParam(required = false) String endDate) {
        IPage<KnowsJobApplication> page = applicationService.pageApplications(pageNum, pageSize, query, beginDate, endDate);
        TableDataInfo rsp = new TableDataInfo();
        rsp.setCode(HttpStatus.SUCCESS);
        rsp.setMsg("查询成功");
        rsp.setRows(page.getRecords());
        rsp.setTotal(page.getTotal());
        return rsp;
    }

    /** ② 详情 */
    @PreAuthorize("@ss.hasPermi('knows:application:query')")
    @GetMapping("/detail/{applicationId}")
    public AjaxResult getInfo(@PathVariable Long applicationId) {
        return success(applicationService.getApplication(applicationId));
    }

    /** ③ 进度时间线 */
    @PreAuthorize("@ss.hasPermi('knows:application:query')")
    @GetMapping("/events/{applicationId}")
    public AjaxResult events(@PathVariable Long applicationId) {
        return success(applicationService.listEvents(applicationId));
    }

    /** ④ 统计看板 */
    @PreAuthorize("@ss.hasPermi('knows:application:list')")
    @GetMapping("/stats")
    public AjaxResult stats() {
        return success(applicationService.stats());
    }

    /** ⑤ 新增投递记录 */
    @Log(title = "投递日志", businessType = BusinessType.INSERT)
    @PreAuthorize("@ss.hasPermi('knows:application:add')")
    @PostMapping
    public AjaxResult add(@RequestBody KnowsJobApplication application) {
        return toAjax(applicationService.insertApplication(application));
    }

    /** ⑥ 修改投递记录（含状态流转，变更会写入时间线） */
    @Log(title = "投递日志", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:application:edit')")
    @PutMapping
    public AjaxResult edit(@RequestBody KnowsJobApplication application) {
        return toAjax(applicationService.updateApplication(application));
    }

    /** ⑦ 手动补记进度备注 */
    @Log(title = "投递日志", businessType = BusinessType.INSERT)
    @PreAuthorize("@ss.hasPermi('knows:application:edit')")
    @PostMapping("/event")
    public AjaxResult addEvent(@RequestBody Map<String, Object> body) {
        Long applicationId = toLong(body.get("applicationId"));
        String note = body.get("note") == null ? null : String.valueOf(body.get("note"));
        String eventDate = body.get("eventDate") == null ? null : String.valueOf(body.get("eventDate"));
        Long eventId = applicationService.addEvent(applicationId, note,
                eventDate == null || eventDate.isBlank() ? null : DateUtils.parseDate(eventDate));
        return success(eventId);
    }

    /** ⑧ 删除投递记录（逻辑删记录与其事件） */
    @Log(title = "投递日志", businessType = BusinessType.DELETE)
    @PreAuthorize("@ss.hasPermi('knows:application:remove')")
    @DeleteMapping("/{applicationId}")
    public AjaxResult remove(@PathVariable Long applicationId) {
        return toAjax(applicationService.deleteApplicationById(applicationId));
    }

    /** ⑨ Excel 导出（条件同列表，不分页） */
    @Log(title = "投递日志", businessType = BusinessType.EXPORT)
    @PreAuthorize("@ss.hasPermi('knows:application:export')")
    @PostMapping("/export")
    public void export(HttpServletResponse response, KnowsJobApplication query,
                       @RequestParam(required = false) String beginDate,
                       @RequestParam(required = false) String endDate) {
        List<KnowsJobApplication> list = applicationService.listApplications(query, beginDate, endDate);
        ExcelUtil<KnowsJobApplication> util = new ExcelUtil<>(KnowsJobApplication.class);
        util.exportExcel(response, list, "秋招投递日志");
    }

    /** 弱类型转 Long（null / 空串返回 null） */
    private Long toLong(Object val) {
        if (val == null || String.valueOf(val).isBlank()) {
            return null;
        }
        return Long.valueOf(String.valueOf(val));
    }
}
