package com.ruoyi.knows.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.knows.domain.KnowsCareer;
import com.ruoyi.knows.service.KnowsCareerService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 职业接口
 *
 * @author 太馨元
 */
@RestController
@RequestMapping("/knows/career")
public class KnowsCareerControlller extends BaseController {

    private final KnowsCareerService knowsCareerService;

    public KnowsCareerControlller(KnowsCareerService knowsCareerService) {
        this.knowsCareerService = knowsCareerService;
    }

    /** 用户端可选职业（仅启用 + 公共或本人） */
    @PreAuthorize("@ss.hasAnyPermi('knows:session:create,knows:resume:list,knows:knowledge:list,knows:interviewer:list,knows:prompt:list,knows:career:list')")
    @GetMapping("/available")
    public AjaxResult available() {
        return success(knowsCareerService.selectAvailableCareers());
    }

    /** 管理端分页（MP 原生分页，勿用 startPage/getDataTable，需手动构造 TableDataInfo） */
    @PreAuthorize("@ss.hasPermi('knows:career:list')")
    @GetMapping("/list")
    public TableDataInfo list(@RequestParam(defaultValue = "1") Integer pageNum,
                              @RequestParam(defaultValue = "10") Integer pageSize,
                              KnowsCareer query) {
        IPage<KnowsCareer> page = knowsCareerService.pageCareers(pageNum, pageSize, query);
        TableDataInfo rsp = new TableDataInfo();
        rsp.setCode(HttpStatus.SUCCESS);
        rsp.setMsg("查询成功");
        rsp.setRows(page.getRecords());
        rsp.setTotal(page.getTotal());
        return rsp;
    }

    /** 详情 */
    @PreAuthorize("@ss.hasPermi('knows:career:query')")
    @GetMapping("/detail/{id}")
    public AjaxResult selectDetail(@PathVariable Long id) {
        return success(knowsCareerService.selectCareerById(id));
    }

    /** 新增 */
    @Log(title = "职业类型", businessType = BusinessType.INSERT)
    @PreAuthorize("@ss.hasPermi('knows:career:add')")
    @PostMapping
    public AjaxResult add(@RequestBody KnowsCareer career) {
        return toAjax(knowsCareerService.insertCareer(career));
    }

    /** 编辑 */
    @Log(title = "职业类型", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:career:edit')")
    @PutMapping
    public AjaxResult edit(@RequestBody KnowsCareer career) {
        return toAjax(knowsCareerService.updateCareer(career));
    }

    /** 删除（级联软删面试官/模板、知识解绑、未结束会话拦截） */
    @Log(title = "职业类型", businessType = BusinessType.DELETE)
    @PreAuthorize("@ss.hasPermi('knows:career:remove')")
    @DeleteMapping("/{careerId}")
    public AjaxResult delete(@PathVariable Long careerId) {
        return toAjax(knowsCareerService.deleteCareerById(careerId));
    }

    /** 启停 */
    @Log(title = "职业类型", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:career:edit')")
    @PutMapping("/changeStatus")
    public AjaxResult changeStatus(@RequestBody KnowsCareer career) {
        return toAjax(knowsCareerService.updateCareerStatus(career));
    }
}
