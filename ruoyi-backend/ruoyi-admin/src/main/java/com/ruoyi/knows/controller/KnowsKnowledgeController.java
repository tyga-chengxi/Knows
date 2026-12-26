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
import com.ruoyi.knows.domain.KnowsKnowledgeDocument;
import com.ruoyi.knows.rag.ingest.KnowledgeIngestCoordinator;
import com.ruoyi.knows.ratelimit.KnowsRateLimit;
import com.ruoyi.knows.ratelimit.RateLimitDimension;
import com.ruoyi.knows.service.IKnowsKnowledgeService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.Map;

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
        IPage<KnowsKnowledge> page = knowsKnowledgeService.pageKnowledge(new Page<>(pageNum, pageSize), knowledge);
        return toTableData(page);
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

    @KnowsRateLimit(rule = "admin-write", dimension = RateLimitDimension.USER, windowSeconds = 60, maxRequests = 30)
    @Log(title = "知识库管理", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:knowledge:edit')")
    @PutMapping("/changeStatus")
    public AjaxResult changeStatus(@RequestBody KnowsKnowledge knowledge) {
        return toAjax(knowsKnowledgeService.updateKnowledgeStatus(knowledge));
    }

    @KnowsRateLimit(rule = "upload", dimension = RateLimitDimension.IP_AND_USER, windowSeconds = 60, maxRequests = 10)
    @Log(title = "知识库管理", businessType = BusinessType.IMPORT)
    @PreAuthorize("@ss.hasPermi('knows:knowledge:add')")
    @PostMapping("/upload")
    public AjaxResult upload(@RequestParam("file") MultipartFile file,
                             @RequestParam(required = false) String tags,
                             @RequestParam(required = false) String sources,
                             @RequestParam(required = false) String isPublic,
                             @RequestParam(required = false) Long careerId) {
        KnowledgeIngestCoordinator.UploadIngestResult res =
                knowsKnowledgeService.uploadDocument(file, tags, sources, isPublic, careerId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("count", res.savedLegacyCount());
        data.put("status", res.status());
        if (res.docId() != null) {
            data.put("docId", res.docId());
        }
        return AjaxResult.success("上传成功,一共入库" + res.savedLegacyCount() + "条知识", data);
    }

    /** 存量知识向量重建（开启异步入库时提交版本集合重建任务，否则走同步兼容路径） */
    @KnowsRateLimit(rule = "admin-write", dimension = RateLimitDimension.GLOBAL, windowSeconds = 60, maxRequests = 5)
    @Log(title = "知识库管理", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:knowledge:edit')")
    @PostMapping("/reindexVector")
    public AjaxResult reindexVector() {
        KnowledgeIngestCoordinator.ReindexSubmitResult res = knowsKnowledgeService.submitReindexVector();
        return AjaxResult.success("已提交异步向量重建任务", res);
    }

    /** 查询知识文档异步入库状态列表 */
    @PreAuthorize("@ss.hasPermi('knows:knowledge:list')")
    @GetMapping("/documents")
    public TableDataInfo listDocuments(@RequestParam(required = false) String title,
                                       @RequestParam(required = false) String status,
                                       @RequestParam(defaultValue = "1") Integer pageNum,
                                       @RequestParam(defaultValue = "10") Integer pageSize) {
        IPage<KnowsKnowledgeDocument> page = knowsKnowledgeService.pageDocuments(
                new Page<>(pageNum, pageSize), title, status);
        return toTableData(page);
    }

    /** 查询单篇知识文档入库详情 */
    @PreAuthorize("@ss.hasPermi('knows:knowledge:list')")
    @GetMapping("/documents/{docId}")
    public AjaxResult getDocument(@PathVariable Long docId) {
        return success(knowsKnowledgeService.selectDocumentById(docId));
    }

    /** 重试知识文档异步切片与向量入库 */
    @Log(title = "知识库管理", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:knowledge:edit')")
    @PostMapping("/documents/{docId}/retry")
    public AjaxResult retryDocument(@PathVariable Long docId) {
        return success(knowsKnowledgeService.retryDocument(docId));
    }

    /** 手动触发一次 MySQL-Qdrant 向量对账（仅管理员/知识运营） */
    @KnowsRateLimit(rule = "admin-write", dimension = RateLimitDimension.GLOBAL, windowSeconds = 60, maxRequests = 5)
    @Log(title = "知识库管理", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:rag:reconcile')")
    @PostMapping("/reconcile")
    public AjaxResult reconcile() {
        return success(knowsKnowledgeService.reconcileRagIndex());
    }

    private TableDataInfo toTableData(IPage<?> page) {
        TableDataInfo rsp = new TableDataInfo();
        rsp.setCode(HttpStatus.SUCCESS);
        rsp.setMsg("查询成功");
        rsp.setRows(page.getRecords());
        rsp.setTotal(page.getTotal());
        return rsp;
    }
}
