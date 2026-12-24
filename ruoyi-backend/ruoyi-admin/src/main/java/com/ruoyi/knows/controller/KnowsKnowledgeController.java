package com.ruoyi.knows.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.constant.HttpStatus;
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
    public TableDataInfo list(KnowsKnowledge knowledge,
                              @RequestParam(defaultValue = "1") Integer pageNum,
                              @RequestParam(defaultValue = "10") Integer pageSize) {
        // MP 原生分页：手动构造 TableDataInfo（与其余 knows 接口一致，统一弃用 PageHelper）
        IPage<KnowsKnowledge> page = knowsKnowledgeService.pageKnowledge(new Page<>(pageNum, pageSize), knowledge);
        TableDataInfo rsp = new TableDataInfo();
        rsp.setCode(HttpStatus.SUCCESS);
        rsp.setMsg("查询成功");
        rsp.setRows(page.getRecords());
        rsp.setTotal(page.getTotal());
        return rsp;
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
    public AjaxResult upload(@RequestParam("file") MultipartFile file,
                             @RequestParam(required = false) String tags,
                             @RequestParam(required = false) String sources,
                             @RequestParam(required = false) String isPublic,
                             @RequestParam(required = false) Long careerId) {
        int count = knowsKnowledgeService.upload(file, tags, sources, isPublic, careerId);
        return success("上传成功,一共入库"+count+"条知识");

    }

    /**
     * 存量知识向量重建/修复（embedding 异常或历史数据回填后调用）
     * 遍历全部启用知识块重新向量化，返回成功行数。
     */
    @Log(title = "知识库管理", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:knowledge:edit')")
    @PostMapping("/reindexVector")
    public AjaxResult reindexVector() {
        int count = knowsKnowledgeService.reindexVector();
        return success("已重建 " + count + " 行知识向量");
    }
}
