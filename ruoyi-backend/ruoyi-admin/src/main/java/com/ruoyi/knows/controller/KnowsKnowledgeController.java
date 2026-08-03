package com.ruoyi.knows.controller;

import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.service.IKnowsKnowledgeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/knows/knowledge")
public class KnowsKnowledgeController extends BaseController {

    @Autowired
    private IKnowsKnowledgeService knowsKnowledgeService;

    @PreAuthorize("@ss.hasPermi('knows:knowledge:list')")
    @GetMapping("/list")
    public TableDataInfo list(KnowsKnowledge knowledge) {
        startPage();
        return getDataTable(knowsKnowledgeService.selectKnowledgeList(knowledge));
    }

    @PreAuthorize("@ss.hasPermi('knows:knowledge:query')")
    @GetMapping("/{id}")
    public AjaxResult getInfo(@PathVariable Long id) {
        return success(knowsKnowledgeService.selectKnowledgeById(id));
    }

    @Log(title = "知识库管理", businessType = BusinessType.INSERT)
    @PreAuthorize("@ss.hasPermi('knows:knowledge:add')")
    @PostMapping
    public AjaxResult add(@RequestBody KnowsKnowledge knowledge) {
        return toAjax(knowsKnowledgeService.insertKnowledge(knowledge));
    }

    @Log(title = "知识库管理", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:knowledge:edit')")
    @PutMapping
    public AjaxResult edit(@RequestBody KnowsKnowledge knowledge) {
        return toAjax(knowsKnowledgeService.updateKnowledge(knowledge));
    }

    @Log(title = "知识库管理", businessType = BusinessType.DELETE)
    @PreAuthorize("@ss.hasPermi('knows:knowledge:remove')")
    @DeleteMapping("/{id}")
    public AjaxResult remove(@PathVariable Long id) {
        return toAjax(knowsKnowledgeService.deleteKnowledgeById(id));
    }

    @Log(title = "知识库管理", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:knowledge:edit')")
    @PutMapping("/changeStatus")
    public AjaxResult changeStatus(@RequestBody KnowsKnowledge knowledge) {
        return toAjax(knowsKnowledgeService.updateKnowledgeStatus(knowledge));
    }

    @Log(title = "知识库管理",businessType = BusinessType.IMPORT)
    @PreAuthorize("@ss.hasPermi('knows:knowledge:add')")
    @PostMapping("/upload")
    public AjaxResult upload(@RequestParam("file")MultipartFile file,
                             @RequestParam(required = false) String tags,
                             @RequestParam(required = false) String  sources
                             ){
        int count =knowsKnowledgeService.upload(file,tags,sources);
        return success("上传成功,一共入库"+count+"条知识");

    }
}
