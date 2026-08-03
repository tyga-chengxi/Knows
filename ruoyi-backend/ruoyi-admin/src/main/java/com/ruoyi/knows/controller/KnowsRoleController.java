package com.ruoyi.knows.controller;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.knows.domain.KnowsRole;
import com.ruoyi.knows.service.IKnowsRoleService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 面试官角色 Controller
 *
 * @author ruoyi
 */
@RestController
@RequestMapping("/knows/role")
public class KnowsRoleController extends BaseController {

    @Autowired
    private IKnowsRoleService knowsRoleService;

    /**
     * 用户端获取可用的面试官列表
     */
    @GetMapping("/available")
    public AjaxResult available() {
        return success(knowsRoleService.selectAvailableRoles());
    }

    /**
     * 管理端分页查询
     */
    @PreAuthorize("@ss.hasPermi('knows:role:list')")
    @GetMapping("/list")
    public TableDataInfo list(KnowsRole role) {
        startPage();
        return getDataTable(knowsRoleService.selectRoleList(role));
    }

    /**
     * 详情
     */
    @PreAuthorize("@ss.hasPermi('knows:role:query')")
    @GetMapping("/{roleId}")
    public AjaxResult getInfo(@PathVariable Long roleId) {
        return success(knowsRoleService.selectRoleById(roleId));
    }

    /**
     * 新增
     */
    @Log(title = "面试官管理", businessType = BusinessType.INSERT)
    @PreAuthorize("@ss.hasPermi('knows:role:add')")
    @PostMapping
    public AjaxResult add(@RequestBody KnowsRole role) {
        return toAjax(knowsRoleService.insertRole(role));
    }

    /**
     * 编辑
     */
    @PreAuthorize("@ss.hasPermi('knows:role:edit')")
    @Log(title = "面试官管理", businessType = BusinessType.UPDATE)
    @PutMapping
    public AjaxResult edit(@RequestBody KnowsRole role) {
        return toAjax(knowsRoleService.updateRole(role));
    }

    /**
     * 删除（逻辑删除）
     */
    @PreAuthorize("@ss.hasPermi('knows:role:remove')")
    @Log(title = "面试官管理", businessType = BusinessType.DELETE)
    @DeleteMapping("/{roleId}")
    public AjaxResult delete(@PathVariable Long roleId) {
        return toAjax(knowsRoleService.deleteRoleById(roleId));
    }

    /**
     * 状态更新
     */
    @PreAuthorize("@ss.hasPermi('knows:role:edit')")
    @PutMapping("/changeStatus")
    @Log(title = "面试官管理", businessType = BusinessType.UPDATE)
    public AjaxResult changeStatus(@RequestBody KnowsRole role) {
        return toAjax(knowsRoleService.updateRoleStatus(role));
    }
}
