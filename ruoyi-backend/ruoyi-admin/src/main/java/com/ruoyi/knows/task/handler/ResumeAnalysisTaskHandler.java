package com.ruoyi.knows.task.handler;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.domain.KnowsCareer;
import com.ruoyi.knows.domain.KnowsResume;
import com.ruoyi.knows.domain.KnowsResumeAnalysis;
import com.ruoyi.knows.mapper.KnowsCareerMapper;
import com.ruoyi.knows.mapper.KnowsResumeAnalysisMapper;
import com.ruoyi.knows.mapper.KnowsResumeMapper;
import com.ruoyi.knows.queue.TaskContext;
import com.ruoyi.knows.queue.TaskHandler;
import com.ruoyi.knows.queue.TaskPermanentException;
import com.ruoyi.knows.queue.TaskRetryableException;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.service.AiService;
import com.ruoyi.knows.service.IKnowsResumeService;
import com.ruoyi.knows.service.IKnowsUserMemoryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * 简历分析任务处理器：只按 TaskContext 的 analysisId 重新查库（不依赖安全上下文/线程本地），
 * 调模型成功后以 CAS(status='0'→'1') 回写报告/评分/标签并沉淀技能记忆；
 * 简历/分析已删除则幂等跳过；可重试异常交给队列退避；终态失败以 CAS(status='0'→'2') 回写原因。
 */
@Component
public class ResumeAnalysisTaskHandler implements TaskHandler {

    private static final Logger log = LoggerFactory.getLogger(ResumeAnalysisTaskHandler.class);
    private static final int ERROR_MAX_LEN = 500;

    private final KnowsResumeAnalysisMapper analysisMapper;
    private final KnowsResumeMapper resumeMapper;
    private final KnowsCareerMapper careerMapper;
    private final AiService aiService;
    private final IKnowsUserMemoryService memoryService;

    public ResumeAnalysisTaskHandler(KnowsResumeAnalysisMapper analysisMapper,
                                     KnowsResumeMapper resumeMapper,
                                     KnowsCareerMapper careerMapper,
                                     AiService aiService,
                                     IKnowsUserMemoryService memoryService) {
        this.analysisMapper = analysisMapper;
        this.resumeMapper = resumeMapper;
        this.careerMapper = careerMapper;
        this.aiService = aiService;
        this.memoryService = memoryService;
    }

    @Override
    public String taskType() {
        return TaskTypes.RESUME_ANALYSIS;
    }

    @Override
    public void handle(TaskContext ctx) throws Exception {
        Long analysisId = resolveAnalysisId(ctx);
        if (analysisId == null) {
            throw new TaskPermanentException("简历分析任务缺少 analysisId");
        }
        KnowsResumeAnalysis analysis = analysisMapper.selectById(analysisId);
        if (analysis == null) {
            return; // 分析已逻辑删除，幂等返回无副作用
        }
        if (!IKnowsResumeService.ST_RUNNING.equals(analysis.getStatus())) {
            return; // 已进入终态（成功/失败），重复投递幂等跳过
        }
        KnowsResume resume = resumeMapper.selectById(analysis.getResumeId());
        if (resume == null) {
            return; // 简历已逻辑删除，迟到任务不复活分析
        }
        String careerName = null;
        if (analysis.getTargetCareerId() != null) {
            KnowsCareer career = careerMapper.selectById(analysis.getTargetCareerId());
            if (career != null) {
                careerName = career.getCareerName();
            }
        }

        Map<String, Object> result;
        try {
            result = aiService.analyzeResume(resume.getRawText(), careerName, analysis.getTargetJd());
        } catch (RuntimeException e) {
            throw new TaskRetryableException(e.getMessage() == null ? "简历分析模型调用失败" : e.getMessage(), e);
        }
        if (result == null) {
            throw new TaskPermanentException("AI 未返回有效内容，请重新分析");
        }

        Object score = result.get("score");
        Object tokenUsage = result.get("tokenUsage");
        int updated = analysisMapper.update(null, new LambdaUpdateWrapper<KnowsResumeAnalysis>()
                .eq(KnowsResumeAnalysis::getAnalysisId, analysisId)
                .eq(KnowsResumeAnalysis::getStatus, IKnowsResumeService.ST_RUNNING)
                .set(KnowsResumeAnalysis::getStatus, IKnowsResumeService.ST_DONE)
                .set(KnowsResumeAnalysis::getReport, result.get("report"))
                .set(KnowsResumeAnalysis::getScore, score instanceof BigDecimal ? score : null)
                .set(KnowsResumeAnalysis::getSkillTags, result.get("skillTags"))
                .set(KnowsResumeAnalysis::getTokenUsage, tokenUsage instanceof Integer ? tokenUsage : null)
                .set(KnowsResumeAnalysis::getModelName, analysis.getModelName())
                .set(KnowsResumeAnalysis::getErrorMsg, null)
                .set(KnowsResumeAnalysis::getUpdateTime, new Date()));
        if (updated == 0) {
            return; // 并发已写终态或被删除，跳过后续记忆沉淀
        }
        log.info("简历分析完成 analysisId={} score={} reportLen={}", analysisId, score,
                result.get("report") == null ? 0 : String.valueOf(result.get("report")).length());
        upsertSkillMemory(analysis, resume, analysisId, result.get("skillTags"));
    }

    @Override
    public void onTerminalFailure(TaskContext ctx, Throwable error) {
        Long analysisId = resolveAnalysisId(ctx);
        if (analysisId == null) {
            return;
        }
        String reason;
        if (error instanceof TaskPermanentException) {
            reason = error.getMessage();
        } else if (error instanceof TaskRetryableException) {
            reason = "分析失败: " + error.getMessage();
        } else {
            reason = error == null || error.getMessage() == null ? "分析失败" : "分析失败: " + error.getMessage();
        }
        markFailed(analysisId, reason);
    }

    private void upsertSkillMemory(KnowsResumeAnalysis analysis, KnowsResume resume,
                                   Long analysisId, Object tags) {
        try {
            if (tags == null || StringUtils.isBlank(String.valueOf(tags))) {
                return;
            }
            List<String> items = new ArrayList<>();
            for (String tag : String.valueOf(tags).split(",")) {
                String t = tag.trim();
                if (!t.isEmpty() && t.length() <= 60) {
                    items.add(t);
                }
            }
            if (!items.isEmpty()) {
                memoryService.upsert(resume.getUserId(), analysis.getTargetCareerId(),
                        IKnowsUserMemoryService.TYPE_SKILL, IKnowsUserMemoryService.SRC_RESUME,
                        String.valueOf(analysisId), items);
            }
        } catch (Exception e) {
            log.warn("简历技能标签沉淀为长期记忆失败 analysisId={}: {}", analysisId, e.getMessage());
        }
    }

    private void markFailed(Long analysisId, String reason) {
        try {
            String msg = reason == null || reason.isBlank() ? "分析失败" : reason;
            if (msg.length() > ERROR_MAX_LEN) {
                msg = msg.substring(0, ERROR_MAX_LEN);
            }
            analysisMapper.update(null, new LambdaUpdateWrapper<KnowsResumeAnalysis>()
                    .eq(KnowsResumeAnalysis::getAnalysisId, analysisId)
                    .eq(KnowsResumeAnalysis::getStatus, IKnowsResumeService.ST_RUNNING)
                    .set(KnowsResumeAnalysis::getStatus, IKnowsResumeService.ST_FAILED)
                    .set(KnowsResumeAnalysis::getErrorMsg, msg)
                    .set(KnowsResumeAnalysis::getUpdateTime, new Date()));
        } catch (Exception e) {
            log.warn("简历分析失败态回写异常 analysisId={}: {}", analysisId, e.getMessage());
        }
    }

    private Long resolveAnalysisId(TaskContext ctx) {
        if (ctx == null) {
            return null;
        }
        if (StringUtils.isNotBlank(ctx.bizId())) {
            Long parsed = parseLong(ctx.bizId());
            if (parsed != null) {
                return parsed;
            }
        }
        String payload = ctx.payload();
        if (StringUtils.isBlank(payload)) {
            return null;
        }
        try {
            JSONObject obj = JSONUtil.parseObj(payload);
            Object value = obj.get(TaskTypes.PAYLOAD_ANALYSIS_ID);
            return value == null ? null : parseLong(String.valueOf(value));
        } catch (Exception e) {
            return null;
        }
    }

    private static Long parseLong(String value) {
        try {
            return Long.valueOf(value.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }
}
