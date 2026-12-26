package com.ruoyi.knows.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.utils.file.FileUtils;
import com.ruoyi.knows.domain.KnowsResume;
import com.ruoyi.knows.domain.KnowsResumeAnalysis;
import com.ruoyi.knows.domain.vo.KnowsResumeVo;
import com.ruoyi.knows.ratelimit.KnowsRateLimit;
import com.ruoyi.knows.ratelimit.RateLimitDimension;
import com.ruoyi.knows.service.IKnowsResumeService;
import com.ruoyi.knows.storage.ResumeDownload;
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
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * 简历智能分析 Controller
 *
 * 流程：POST /upload（上传并触发分析，立即返回 analysisId）
 *       → GET /analysis/{analysisId} 轮询（0解析中 1已生成 2失败）
 *       → 失败可 POST /analysis/{analysisId}/retry；换方向/JD 可 POST /analyze/{resumeId} 重新分析
 *
 * @author ruoyi
 */
@RestController
@RequestMapping("/knows/resume")
public class KnowsResumeController extends BaseController {

    private final IKnowsResumeService resumeService;

    public KnowsResumeController(IKnowsResumeService resumeService) {
        this.resumeService = resumeService;
    }

    /** ① 简历列表（分页，含最新分析摘要） */
    @PreAuthorize("@ss.hasPermi('knows:resume:list')")
    @GetMapping("/list")
    public TableDataInfo list(@RequestParam(defaultValue = "1") Integer pageNum,
                              @RequestParam(defaultValue = "10") Integer pageSize,
                              @RequestParam(required = false) String resumeName,
                              @RequestParam(required = false) String analysisStatus) {
        IPage<KnowsResumeVo> page = resumeService.pageResumes(pageNum, pageSize, resumeName, analysisStatus);
        TableDataInfo rsp = new TableDataInfo();
        rsp.setCode(HttpStatus.SUCCESS);
        rsp.setMsg("查询成功");
        rsp.setRows(page.getRecords());
        rsp.setTotal(page.getTotal());
        return rsp;
    }

    /** ② 简历详情（含最新分析报告与解析全文） */
    @PreAuthorize("@ss.hasPermi('knows:resume:query')")
    @GetMapping("/detail/{resumeId}")
    public AjaxResult getInfo(@PathVariable Long resumeId) {
        return success(resumeService.getResumeDetail(resumeId));
    }

    /** ③ 上传简历并触发分析（返回 resumeId + 首次分析ID，前端据此轮询） */
    @KnowsRateLimit(rule = "upload", dimension = RateLimitDimension.IP_AND_USER, windowSeconds = 60, maxRequests = 10)
    @Log(title = "简历分析", businessType = BusinessType.IMPORT, excludeParamNames = {"targetJd"})
    @PreAuthorize("@ss.hasPermi('knows:resume:add')")
    @PostMapping("/upload")
    public AjaxResult upload(@RequestParam("file") MultipartFile file,
                             @RequestParam(required = false) String resumeName,
                             @RequestParam(required = false) Long targetCareerId,
                             @RequestParam(required = false) String targetJd) {
        IKnowsResumeService.UploadResult result = resumeService.upload(file, resumeName, targetCareerId, targetJd);
        Map<String, Object> data = new HashMap<>();
        data.put("resumeId", result.resumeId());
        data.put("analysisId", result.analysisId());
        return success(data);
    }

    /** ④ 换方向/JD 重新分析（新建分析任务，保留历史报告） */
    @KnowsRateLimit(rule = "upload", dimension = RateLimitDimension.IP_AND_USER, windowSeconds = 60, maxRequests = 10)
    @Log(title = "简历分析", businessType = BusinessType.UPDATE, excludeParamNames = {"targetJd"})
    @PreAuthorize("@ss.hasPermi('knows:resume:analyze')")
    @PostMapping("/analyze/{resumeId}")
    public AjaxResult reanalyze(@PathVariable Long resumeId,
                                @RequestBody(required = false) Map<String, Object> body) {
        Long targetCareerId = toLong(body == null ? null : body.get("targetCareerId"));
        String targetJd = body == null || body.get("targetJd") == null ? null : String.valueOf(body.get("targetJd"));
        Long analysisId = resumeService.reanalyze(resumeId, targetCareerId, targetJd);
        Map<String, Object> data = new HashMap<>();
        data.put("resumeId", resumeId);
        data.put("analysisId", analysisId);
        return success(data);
    }

    /** ⑤ 分析结果查询（前端 2s 轮询） */
    @PreAuthorize("@ss.hasPermi('knows:resume:query')")
    @GetMapping("/analysis/{analysisId}")
    public AjaxResult getAnalysis(@PathVariable Long analysisId) {
        KnowsResumeAnalysis analysis = resumeService.getAnalysis(analysisId);
        return success(analysis);
    }

    /** ⑥ 重试失败的分析 */
    @Log(title = "简历分析", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:resume:analyze')")
    @PostMapping("/analysis/{analysisId}/retry")
    public AjaxResult retryAnalysis(@PathVariable Long analysisId) {
        resumeService.retryAnalysis(analysisId);
        return success();
    }

    /** ⑦ 修改简历名称 */
    @Log(title = "简历分析", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:resume:edit')")
    @PutMapping
    public AjaxResult edit(@RequestBody KnowsResume resume) {
        return toAjax(resumeService.updateResume(resume));
    }

    /** ⑧ 删除简历（逻辑删简历与分析，并物理删除原文件） */
    @Log(title = "简历分析", businessType = BusinessType.DELETE)
    @PreAuthorize("@ss.hasPermi('knows:resume:remove')")
    @DeleteMapping("/{resumeId}")
    public AjaxResult remove(@PathVariable Long resumeId) {
        return toAjax(resumeService.deleteResumeById(resumeId));
    }

    /** ⑨ 下载简历原文件（归属校验后流式返回，不暴露磁盘路径） */
    @Log(title = "简历分析", businessType = BusinessType.EXPORT)
    @PreAuthorize("@ss.hasPermi('knows:resume:query')")
    @GetMapping("/download/{resumeId}")
    public void download(@PathVariable Long resumeId, HttpServletResponse response) throws IOException {
        try (ResumeDownload download = resumeService.download(resumeId)) {
            FileUtils.setAttachmentResponseHeader(response, download.downloadName());
            String contentType = download.contentType();
            response.setContentType(contentType == null || contentType.isBlank()
                    ? "application/octet-stream" : contentType);
            if (download.size() >= 0) {
                response.setContentLengthLong(download.size());
            }
            OutputStream out = response.getOutputStream();
            try (InputStream in = download.stream()) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (n > 0) {
                        out.write(buffer, 0, n);
                    }
                }
            }
            out.flush();
        }
    }

    /** 弱类型转 Long（null / 空串返回 null） */
    private Long toLong(Object val) {
        if (val == null || String.valueOf(val).isBlank()) {
            return null;
        }
        return Long.valueOf(String.valueOf(val));
    }
}
