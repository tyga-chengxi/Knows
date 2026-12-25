package com.ruoyi.knows.controller;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.knows.domain.KnowsPromptTemplate;
import com.ruoyi.knows.service.KnowsPromptTemplateService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 提示词模板接口（归属跟随所属职业）
 *
 * @author 太馨元
 */
@RestController
@RequestMapping("/knows/prompt")
public class KnowsPromptTemplateController extends BaseController {

    private final KnowsPromptTemplateService templateService;

    public KnowsPromptTemplateController(KnowsPromptTemplateService templateService) {
        this.templateService = templateService;
    }

    /** 某职业下 1~5 全部模板（管理端模板编辑表单用） */
    @PreAuthorize("@ss.hasPermi('knows:prompt:list')")
    @GetMapping("/career/{careerId}")
    public AjaxResult listByCareer(@PathVariable Long careerId) {
        List<KnowsPromptTemplate> list = templateService.selectTemplatesByCareer(careerId);
        return success(list);
    }

    /** 单条（职业×难度） */
    @PreAuthorize("@ss.hasPermi('knows:prompt:query')")
    @GetMapping("/{careerId}/{difficulty}")
    public AjaxResult getOne(@PathVariable Long careerId, @PathVariable Integer difficulty) {
        return success(templateService.selectTemplate(careerId, difficulty));
    }

    /** 新增 */
    @Log(title = "提示词模板", businessType = BusinessType.INSERT, excludeParamNames = {"systemPrompt"})
    @PreAuthorize("@ss.hasPermi('knows:prompt:add')")
    @PostMapping
    public AjaxResult add(@RequestBody KnowsPromptTemplate template) {
        return toAjax(templateService.insertTemplate(template));
    }

    /** 编辑 */
    @Log(title = "提示词模板", businessType = BusinessType.UPDATE, excludeParamNames = {"systemPrompt"})
    @PreAuthorize("@ss.hasPermi('knows:prompt:edit')")
    @PutMapping
    public AjaxResult edit(@RequestBody KnowsPromptTemplate template) {
        return toAjax(templateService.updateTemplate(template));
    }

    /** 删除 */
    @Log(title = "提示词模板", businessType = BusinessType.DELETE)
    @PreAuthorize("@ss.hasPermi('knows:prompt:remove')")
    @DeleteMapping("/{templateId}")
    public AjaxResult delete(@PathVariable Long templateId) {
        return toAjax(templateService.deleteTemplateById(templateId));
    }
}
