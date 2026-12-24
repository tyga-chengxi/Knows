package com.ruoyi.knows.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.common.annotation.Log;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.page.TableDataInfo;
import com.ruoyi.common.enums.BusinessType;
import com.ruoyi.common.utils.file.FileUtils;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.domain.vo.KnowsReviewVo;
import com.ruoyi.knows.domain.vo.KnowsSessionVo;
import com.ruoyi.knows.service.IKnowsSessionService;
import com.ruoyi.knows.service.IKnowsWordExportService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/knows/session")
public class KnowsSessionController extends BaseController {

    private final IKnowsSessionService sessionService;
    private final IKnowsWordExportService wordExportService;

    public KnowsSessionController(IKnowsSessionService sessionService,
                                  IKnowsWordExportService wordExportService) {
        this.sessionService = sessionService;
        this.wordExportService = wordExportService;
    }

    /** ① 创建会话 */
    @PreAuthorize("@ss.hasPermi('knows:session:create')")
    @PostMapping("/create")
    public AjaxResult create(@RequestBody Map<String, Object> body) {
        // 三步向导入参：职业ID × 难度1~5 × 面试官ID + 可选关联简历（弱类型解析，容忍数字/字符串混传）
        Long careerId = toLong(body.get("careerId"));
        Integer difficultyLevel = body.get("difficultyLevel") == null ? null
                : Integer.valueOf(String.valueOf(body.get("difficultyLevel")));
        Long interviewerId = toLong(body.get("interviewerId"));
        Long resumeId = toLong(body.get("resumeId"));
        KnowsInterviewSession session = sessionService.createSession(careerId, difficultyLevel, interviewerId, resumeId);
        return success(session);
    }

    /** 弱类型转 Long（null / 空串返回 null） */
    private Long toLong(Object val) {
        if (val == null || String.valueOf(val).isBlank()) return null;
        return Long.valueOf(String.valueOf(val));
    }

    /** ② 历史会话列表（分页，行级数据过滤，复盘入口） */
    @PreAuthorize("@ss.hasPermi('knows:session:list')")
    @GetMapping("/list")
    public TableDataInfo list(@RequestParam(defaultValue = "1") Integer pageNum,
                              @RequestParam(defaultValue = "10") Integer pageSize,
                              @RequestParam(required = false) String status) {
        IPage<KnowsSessionVo> page = sessionService.pageSessions(pageNum, pageSize, status);
        // MP 原生分页：手动构造 TableDataInfo（BaseController.getDataTable 基于 PageHelper，与 MP Page 不兼容）
        TableDataInfo rsp = new TableDataInfo();
        rsp.setCode(HttpStatus.SUCCESS);
        rsp.setMsg("查询成功");
        rsp.setRows(page.getRecords());
        rsp.setTotal(page.getTotal());
        return rsp;
    }

    /** ③ 复盘详情（会话信息 + 面试官名 + 全量打分问答） */
    @PreAuthorize("@ss.hasPermi('knows:session:list')")
    @GetMapping("/review/{sessionId}")
    public AjaxResult review(@PathVariable String sessionId) {
        KnowsReviewVo vo = sessionService.getReviewDetail(sessionId);
        return success(vo);
    }

    /** ④ 结束会话 */
    @Log(title = "面试会话", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:session:end')")
    @PostMapping("/end/{sessionId}")
    public AjaxResult end(@PathVariable String sessionId) {
        sessionService.endSession(sessionId);
        return success();
    }

    /** ⑤ Word 全量导出（复盘固定结构：会话信息 + 综合评价[含薄弱点] + 全量打分问答） */
    @Log(title = "面试复盘", businessType = BusinessType.EXPORT)
    @PreAuthorize("@ss.hasPermi('knows:word:export')")
    @GetMapping("/export/{sessionId}")
    public void exportWord(@PathVariable String sessionId, HttpServletResponse response) throws IOException {
        byte[] data = wordExportService.exportWord(sessionId);
        // 附件下载响应头（兼容中文文件名，透出 download-filename 供前端 blob 下载）
        FileUtils.setAttachmentResponseHeader(response, "面试复盘.docx");
        response.setContentType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        response.setContentLength(data.length);
        response.getOutputStream().write(data);
        response.getOutputStream().flush();
    }

    /** ⑥ 重试异步复盘总结（结束接口已立即返回；评价生成失败后在此手动触发，需归属校验） */
    @Log(title = "面试会话", businessType = BusinessType.UPDATE)
    @PreAuthorize("@ss.hasPermi('knows:session:end')")
    @PostMapping("/retrySummary/{sessionId}")
    public AjaxResult retrySummary(@PathVariable String sessionId) {
        sessionService.retrySummary(sessionId);
        return success();
    }
}
