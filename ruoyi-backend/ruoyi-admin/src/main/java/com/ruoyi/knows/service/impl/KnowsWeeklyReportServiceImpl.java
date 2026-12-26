package com.ruoyi.knows.service.impl;

import com.alibaba.fastjson2.JSON;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.knows.common.KnowsMailSender;
import com.ruoyi.knows.common.KnowsMailTemplate;
import com.ruoyi.knows.common.logging.LogMasker;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.domain.KnowsJobApplication;
import com.ruoyi.knows.domain.KnowsJobApplicationEvent;
import com.ruoyi.knows.domain.KnowsNotifySetting;
import com.ruoyi.knows.domain.KnowsWeeklyReport;
import com.ruoyi.knows.mapper.KnowsInterviewSessionMapper;
import com.ruoyi.knows.mapper.KnowsJobApplicationEventMapper;
import com.ruoyi.knows.mapper.KnowsJobApplicationMapper;
import com.ruoyi.knows.mapper.KnowsWeeklyReportMapper;
import com.ruoyi.knows.queue.TaskQueue;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.queue.TaskSubmitRequest;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.service.AiService;
import com.ruoyi.knows.service.IKnowsNotifyService;
import com.ruoyi.knows.service.IKnowsUserMemoryService;
import com.ruoyi.knows.service.IKnowsWeeklyReportService;
import com.ruoyi.knows.utils.WeeklyReportKeys;
import com.ruoyi.common.core.domain.entity.SysDictData;
import com.ruoyi.system.mapper.SysDictDataMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 周报复盘实现
 *
 * 关键设计：
 *   1) **抢占式幂等**：先以 (user_id, week_key) 插入占位行，插入冲突即"本周已生成"，直接返回 ——
 *      相比"先查再插"，这个写法在并发/多实例下也是安全的；
 *   2) **无数据不打扰**：本周既无面试又无投递时标记「无数据跳过」且不发信，避免每周收到一封空洞邮件；
 *   3) **一份生成两处使用**：周报正文的「薄弱知识点」段同时沉淀进长期记忆，
 *      下次模拟面试的 Prompt 会自动带上 —— 不为长期记忆单独再跑一次模型；
 *   4) **重生成走独立发信键**：手动重生成不会被"本周已发"的去重挡住，同时在通知日志里留痕。
 *
 * @author ruoyi
 */
@Slf4j
@Service
public class KnowsWeeklyReportServiceImpl implements IKnowsWeeklyReportService {

    /** 终态投递（与 IKnowsJobApplicationService 的语义保持一致：Offer/已挂/已放弃） */
    private static final Set<String> TERMINAL_STATUS = Set.of("6", "7", "8");

    /** 周报正文存取上限（longtext，这里给个防御性上限） */
    private static final int REPORT_MAX_CHARS = 8000;

    private final KnowsWeeklyReportMapper reportMapper;
    private final KnowsInterviewSessionMapper sessionMapper;
    private final KnowsJobApplicationMapper applicationMapper;
    private final KnowsJobApplicationEventMapper eventMapper;
    private final SysDictDataMapper dictDataMapper;
    private final IKnowsNotifyService notifyService;
    private final IKnowsUserMemoryService memoryService;
    private final KnowsMailSender mailSender;
    private final AiService aiService;
    private final TaskQueue taskQueue;
    /** 生成模型名（与 AI 配置一致，取不到留空） */
    @Value("${spring.ai.dashscope.chat.options.model:}")
    private String modelName;

    public KnowsWeeklyReportServiceImpl(KnowsWeeklyReportMapper reportMapper,
                                       KnowsInterviewSessionMapper sessionMapper,
                                       KnowsJobApplicationMapper applicationMapper,
                                       KnowsJobApplicationEventMapper eventMapper,
                                       SysDictDataMapper dictDataMapper,
                                       IKnowsNotifyService notifyService,
                                       IKnowsUserMemoryService memoryService,
                                       KnowsMailSender mailSender,
                                       AiService aiService,
                                       TaskQueue taskQueue) {
        this.reportMapper = reportMapper;
        this.sessionMapper = sessionMapper;
        this.applicationMapper = applicationMapper;
        this.eventMapper = eventMapper;
        this.dictDataMapper = dictDataMapper;
        this.notifyService = notifyService;
        this.memoryService = memoryService;
        this.mailSender = mailSender;
        this.aiService = aiService;
        this.taskQueue = taskQueue;
    }

    @Override
    public int generateForAllEnabled() {
        List<KnowsNotifySetting> settings = notifyService.listEnabled(IKnowsNotifyService.TYPE_WEEKLY);
        if (settings.isEmpty()) {
            return 0;
        }
        LocalDate today = LocalDate.now();
        LocalDate weekStart = WeeklyReportKeys.weekStartOf(WeeklyReportKeys.weekKeyOf(today));
        LocalDate weekEnd = weekStart.plusDays(6);
        String weekKey = WeeklyReportKeys.weekKeyOf(today);
        int generated = 0;
        for (KnowsNotifySetting setting : settings) {
            try {
                if (generateOne(setting, weekKey, weekStart, weekEnd)) {
                    generated++;
                }
            } catch (Exception e) {
                // 单个用户失败不影响其他用户
                log.warn("[周报] 用户 {} 生成失败: {}", setting.getUserId(), e.getMessage());
            }
        }
        log.info("[周报] 本轮完成 weekKey={} 开启用户数={} 实际生成={}", weekKey, settings.size(), generated);
        return generated;
    }

    @Override
    public int enqueueForAllEnabled() {
        List<KnowsNotifySetting> settings = notifyService.listEnabled(IKnowsNotifyService.TYPE_WEEKLY);
        if (settings.isEmpty()) {
            return 0;
        }
        String weekKey = WeeklyReportKeys.weekKeyOf(LocalDate.now());
        int enqueued = 0;
        for (KnowsNotifySetting setting : settings) {
            Long userId = setting.getUserId();
            try {
                TaskSubmitRequest request = TaskSubmitRequest.builder()
                        .taskKey(WeeklyReportKeys.reportTaskKey(weekKey, userId))
                        .taskType(TaskTypes.WEEKLY_REPORT)
                        .stream(TaskStream.WEEKLY)
                        .bizType(TaskTypes.WEEKLY_REPORT)
                        .bizId(weekKey)
                        .userId(userId)
                        .payload(JSON.toJSONString(Map.of(
                                TaskTypes.PAYLOAD_USER_ID, userId,
                                TaskTypes.PAYLOAD_WEEK_KEY, weekKey)))
                        .maxAttempts(TaskTypes.BIZ_MAX_ATTEMPTS)
                        .build();
                taskQueue.submit(request);
                enqueued++;
            } catch (Exception e) {
                log.warn("[周报] 用户 {} 入队失败: {}", userId, e.getMessage());
            }
        }
        log.info("[周报] 本轮入队 weekKey={} 开启用户数={} 提交任务数={}", weekKey, settings.size(), enqueued);
        return enqueued;
    }

    @Override
    public boolean generateForUser(Long userId, String weekKey) {
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("用户ID不能为空");
        }
        WeeklyReportKeys.reportTaskKey(weekKey, userId);
        KnowsNotifySetting setting = notifyService.getSetting(userId);
        if (setting == null) {
            return false;
        }
        return generateOne(setting, weekKey.trim(),
                WeeklyReportKeys.weekStartOf(weekKey), WeeklyReportKeys.weekEndOf(weekKey));
    }

    /** 为单个用户生成并推送周报；返回是否真正生成了报告（跳过/失败返回 false） */
    private boolean generateOne(KnowsNotifySetting setting, String weekKey, LocalDate weekStart, LocalDate weekEnd) {
        Long userId = setting.getUserId();

        // ① 抢占本周：唯一键冲突即已生成过（幂等）
        KnowsWeeklyReport claim = new KnowsWeeklyReport();
        claim.setUserId(userId);
        claim.setWeekKey(weekKey);
        claim.setWeekStart(toDate(weekStart));
        claim.setWeekEnd(toDate(weekEnd));
        claim.setStatus(ST_RUNNING);
        claim.setEmailStatus(EMAIL_NONE);
        claim.setModelName(modelName);
        try {
            reportMapper.insert(claim);
        } catch (DuplicateKeyException e) {
            log.info("[周报] 本周已生成，跳过 userId={} weekKey={}", userId, weekKey);
            return false;
        }
        Long reportId = claim.getReportId();

        // ② 汇总本周数据
        Map<String, Object> stats = collectStats(userId, weekStart, weekEnd,
                setting.getIdleDaysThreshold() == null ? 4 : setting.getIdleDaysThreshold());
        int interviewCount = intOf(stats.get("interviewCount"));
        int weekApplyCount = intOf(stats.get("weekApplyCount"));
        if (interviewCount == 0 && weekApplyCount == 0) {
            updateReport(reportId, ST_NO_DATA, EMAIL_NONE, null, null, null, "本周无面试与投递数据");
            log.info("[周报] 本周无数据，跳过推送 userId={} weekKey={}", userId, weekKey);
            return false;
        }

        // ③ 生成复盘（失败可手动重生成）
        Map<String, Object> review;
        try {
            review = aiService.weeklyReview(buildStatsText(stats), null);
        } catch (Exception e) {
            updateReport(reportId, ST_FAILED, EMAIL_NONE, null, null, null, "生成异常: " + e.getMessage());
            return false;
        }
        if (review == null) {
            updateReport(reportId, ST_FAILED, EMAIL_NONE, null, null, null, "AI 未返回有效内容");
            return false;
        }
        String report = String.valueOf(review.get("report"));
        if (report.length() > REPORT_MAX_CHARS) {
            report = report.substring(0, REPORT_MAX_CHARS);
        }
        Integer tokens = review.get("tokenUsage") instanceof Integer t ? t : null;
        updateReport(reportId, ST_DONE, EMAIL_NONE, report, JSON.toJSONString(stats), tokens, null);

        // ④ 薄弱点沉淀为长期记忆（与周报共用同一次生成，不额外调用模型）
        try {
            @SuppressWarnings("unchecked")
            List<String> weakPoints = review.get("weakPoints") instanceof List<?> list
                    ? (List<String>) list : List.of();
            memoryService.upsert(userId, null, IKnowsUserMemoryService.TYPE_WEAK,
                    IKnowsUserMemoryService.SRC_WEEKLY, String.valueOf(reportId), weakPoints);
        } catch (Exception e) {
            log.warn("[周报] 薄弱点沉淀失败 userId={}: {}", userId, e.getMessage());
        }

        // ⑤ 邮件推送
        sendWeeklyMail(setting, reportId, weekKey, weekStart, weekEnd, report, stats, false);
        return true;
    }

    @Override
    public Long regenerate(Long reportId) {
        KnowsWeeklyReport report = requireOwned(reportId, SecurityUtils.getUserId());
        KnowsNotifySetting setting = notifyService.getSetting(report.getUserId());
        LocalDate weekStart = toLocalDate(report.getWeekStart());
        LocalDate weekEnd = toLocalDate(report.getWeekEnd());

        Map<String, Object> stats = collectStats(report.getUserId(), weekStart, weekEnd,
                setting.getIdleDaysThreshold() == null ? 4 : setting.getIdleDaysThreshold());
        Map<String, Object> review;
        try {
            review = aiService.weeklyReview(buildStatsText(stats), null);
        } catch (Exception e) {
            updateReport(reportId, ST_FAILED, EMAIL_FAILED, null, null, null, "重生成异常: " + e.getMessage());
            throw new ServiceException("重新生成失败: " + e.getMessage());
        }
        if (review == null) {
            updateReport(reportId, ST_FAILED, EMAIL_FAILED, null, null, null, "AI 未返回有效内容");
            throw new ServiceException("重新生成失败：AI 未返回有效内容");
        }
        String content = String.valueOf(review.get("report"));
        if (content.length() > REPORT_MAX_CHARS) {
            content = content.substring(0, REPORT_MAX_CHARS);
        }
        Integer tokens = review.get("tokenUsage") instanceof Integer t ? t : null;
        updateReport(reportId, ST_DONE, EMAIL_NONE, content, JSON.toJSONString(stats), tokens, null);

        try {
            @SuppressWarnings("unchecked")
            List<String> weakPoints = review.get("weakPoints") instanceof List<?> list
                    ? (List<String>) list : List.of();
            memoryService.upsert(report.getUserId(), null, IKnowsUserMemoryService.TYPE_WEAK,
                    IKnowsUserMemoryService.SRC_WEEKLY, String.valueOf(reportId), weakPoints);
        } catch (Exception e) {
            log.warn("[周报] 重生成薄弱点沉淀失败 reportId={}: {}", reportId, e.getMessage());
        }

        sendWeeklyMail(setting, reportId, report.getWeekKey(), weekStart, weekEnd, content, stats, true);
        return reportId;
    }

    @Override
    public List<KnowsWeeklyReport> listMine(Long userId, int limit) {
        int n = limit <= 0 ? 20 : Math.min(limit, 100);
        return reportMapper.selectList(new LambdaQueryWrapper<KnowsWeeklyReport>()
                .eq(KnowsWeeklyReport::getUserId, userId)
                .orderByDesc(KnowsWeeklyReport::getReportId)
                .last("LIMIT " + n));
    }

    @Override
    public KnowsWeeklyReport getMine(Long userId, Long reportId) {
        return requireOwned(reportId, userId);
    }

    // ------------------------------------------------------------------
    // 发信
    // ------------------------------------------------------------------

    /**
     * 发送周报邮件
     *
     * @param manual 手动重生成：使用带时间戳的独立发信键，避免被"本周已发"的去重挡住；自动任务用 weekKey 去重
     */
    private void sendWeeklyMail(KnowsNotifySetting setting, Long reportId, String weekKey,
                                LocalDate weekStart, LocalDate weekEnd,
                                String report, Map<String, Object> stats, boolean manual) {
        Long userId = setting.getUserId();
        String bizKey = manual ? weekKey + "-manual-" + System.currentTimeMillis() : weekKey;
        String title = "【Knows 周报】本周面试与投递复盘";
        String summary = String.valueOf(stats.get("summaryText"));

        Long logId = notifyService.claim(userId, IKnowsNotifyService.TYPE_WEEKLY, bizKey);
        if (logId == null) {
            log.info("[周报] 发信键已被占用，跳过发送 userId={} bizKey={}", userId, bizKey);
            return;
        }
        String email = notifyService.resolveEmail(setting);
        if (!mailSender.isConfigured()) {
            notifyService.markResult(logId, IKnowsNotifyService.LOG_NO_CONFIG, email, title, summary, 1,
                    "邮件通道未配置（缺少 MAIL_USERNAME/MAIL_PASSWORD）");
            updateEmailStatus(reportId, EMAIL_NO_CONFIG);
            return;
        }
        if (email.isBlank()) {
            notifyService.markResult(logId, IKnowsNotifyService.LOG_SKIPPED, "", title, summary, 1, "未找到收件邮箱");
            updateEmailStatus(reportId, EMAIL_NO_CONFIG);
            return;
        }
        try {
            String html = KnowsMailTemplate.weeklyBody("这是你本周的秋招复盘报告：",
                    formatRange(weekStart, weekEnd),
                    String.valueOf(stats.getOrDefault("statHtml", "")), report);
            mailSender.sendHtml(email, title, html);
            notifyService.markResult(logId, IKnowsNotifyService.LOG_SENT, email, title, summary, 1, null);
            updateEmailStatus(reportId, EMAIL_SENT);
        } catch (Exception e) {
            log.warn("[周报] 邮件发送失败 userId={} to={} err={}", userId, LogMasker.maskEmail(email), e.getMessage());
            notifyService.markResult(logId, IKnowsNotifyService.LOG_FAILED, email, title, summary, 1, e.getMessage());
            updateEmailStatus(reportId, EMAIL_FAILED);
        }
    }

    // ------------------------------------------------------------------
    // 统计
    // ------------------------------------------------------------------

    /** 汇总本周面试与投递数据（含当前投递管道快照，便于周报点评"整体进展"） */
    private Map<String, Object> collectStats(Long userId, LocalDate weekStart, LocalDate weekEnd, int idleDays) {
        Date start = toDate(weekStart);
        Date end = toDate(weekEnd.plusDays(1));   // 结束日含当天
        Map<String, Object> stats = new HashMap<>();

        // 面试：本周开始的会话
        List<KnowsInterviewSession> sessions = sessionMapper.selectList(new LambdaQueryWrapper<KnowsInterviewSession>()
                .eq(KnowsInterviewSession::getUserId, userId)
                .ge(KnowsInterviewSession::getStartedAt, start)
                .lt(KnowsInterviewSession::getStartedAt, end));
        int scored = 0;
        BigDecimal sum = BigDecimal.ZERO;
        BigDecimal max = null;
        int rounds = 0;
        Map<String, Integer> careerCount = new LinkedHashMap<>();
        for (KnowsInterviewSession s : sessions) {
            if (s.getScoreTotal() != null) {
                scored++;
                sum = sum.add(s.getScoreTotal());
                if (max == null || s.getScoreTotal().compareTo(max) > 0) {
                    max = s.getScoreTotal();
                }
            }
            if (s.getTotalRounds() != null) {
                rounds += s.getTotalRounds();
            }
            String career = s.getCareerName() == null ? "未指定方向" : s.getCareerName();
            careerCount.merge(career, 1, Integer::sum);
        }
        BigDecimal avg = scored == 0 ? null : sum.divide(BigDecimal.valueOf(scored), 1, RoundingMode.HALF_UP);
        stats.put("interviewCount", sessions.size());
        stats.put("scoredCount", scored);
        stats.put("avgScore", avg);
        stats.put("maxScore", max);
        stats.put("totalRounds", rounds);
        stats.put("careerCount", careerCount);
        stats.put("careerSummary", joinCounts(careerCount));

        // 投递：本周新增
        List<KnowsJobApplication> weekApps = applicationMapper.selectList(new LambdaQueryWrapper<KnowsJobApplication>()
                .eq(KnowsJobApplication::getUserId, userId)
                .and(w -> w.ge(KnowsJobApplication::getApplyDate, start)
                        .lt(KnowsJobApplication::getApplyDate, end)
                        .or(o -> o.isNull(KnowsJobApplication::getApplyDate)
                                .ge(KnowsJobApplication::getCreateTime, start)
                                .lt(KnowsJobApplication::getCreateTime, end))));
        stats.put("weekApplyCount", weekApps.size());

        // 当前管道快照（全部未删除投递按状态分组）+ 停滞项
        List<KnowsJobApplication> allApps = applicationMapper.selectList(new LambdaQueryWrapper<KnowsJobApplication>()
                .eq(KnowsJobApplication::getUserId, userId));
        Map<String, Integer> statusCount = new LinkedHashMap<>();
        int stalled = 0;
        Date idleCutoff = toDate(LocalDate.now().minusDays(idleDays));
        for (KnowsJobApplication a : allApps) {
            String st = a.getStatus() == null ? "0" : a.getStatus();
            statusCount.merge(st, 1, Integer::sum);
            boolean terminal = TERMINAL_STATUS.contains(st);
            Date last = a.getUpdateTime() == null ? a.getCreateTime() : a.getUpdateTime();
            if (!terminal && last != null && last.before(idleCutoff)) {
                stalled++;
            }
        }
        stats.put("statusSummary", mapStatusLabels(statusCount));
        stats.put("statusSummaryText", joinCounts(mapStatusLabels(statusCount)));
        stats.put("pipelineTotal", allApps.size());
        stats.put("stalledCount", stalled);

        // 本周状态推进次数（时间线事件）
        Long advanced = eventMapper.selectCount(new LambdaQueryWrapper<KnowsJobApplicationEvent>()
                .eq(KnowsJobApplicationEvent::getUserId, userId)
                .isNotNull(KnowsJobApplicationEvent::getToStatus)
                .ge(KnowsJobApplicationEvent::getEventDate, start)
                .lt(KnowsJobApplicationEvent::getEventDate, end));
        stats.put("advancedCount", advanced == null ? 0 : advanced.intValue());

        stats.put("summaryText", buildSummary(stats));
        stats.put("statHtml", buildStatHtml(stats));
        return stats;
    }

    /** 紧凑统计文本（喂给模型，控制 token 体量） */
    private String buildStatsText(Map<String, Object> stats) {
        StringBuilder sb = new StringBuilder();
        sb.append("【面试】本周 ").append(intOf(stats.get("interviewCount"))).append(" 场");
        String careerSummary = String.valueOf(stats.get("careerSummary"));
        if (!"".equals(careerSummary)) {
            sb.append("（").append(careerSummary).append("）");
        }
        Object avg = stats.get("avgScore");
        if (avg != null) {
            sb.append("；已评分 ").append(intOf(stats.get("scoredCount")))
              .append(" 场，平均分 ").append(avg).append("，最高 ").append(stats.get("maxScore"));
        } else if (intOf(stats.get("interviewCount")) > 0) {
            sb.append("；评分仍在生成或未生成");
        }
        sb.append("；累计对话轮数 ").append(intOf(stats.get("totalRounds"))).append("\n");

        sb.append("【投递】本周新增 ").append(intOf(stats.get("weekApplyCount"))).append(" 条；")
          .append("整体在途 ").append(intOf(stats.get("pipelineTotal"))).append(" 条，当前状态分布：")
          .append(stats.get("statusSummaryText")).append("；本周状态推进 ")
          .append(intOf(stats.get("advancedCount"))).append(" 次；")
          .append("停滞超过阈值 ").append(intOf(stats.get("stalledCount"))).append(" 条");
        return sb.toString();
    }

    /** 站内/邮件展示用的单行摘要 */
    private String buildSummary(Map<String, Object> stats) {
        return "面试 " + intOf(stats.get("interviewCount")) + " 场，本周投递 "
                + intOf(stats.get("weekApplyCount")) + " 条，在途 "
                + intOf(stats.get("pipelineTotal")) + " 条";
    }

    /** 邮件中的统计小卡片 */
    private String buildStatHtml(Map<String, Object> stats) {
        StringBuilder sb = new StringBuilder();
        sb.append("<div style=\"font-size:13px;color:#4e5969;line-height:1.9;\">");
        sb.append("面试：<b>").append(intOf(stats.get("interviewCount"))).append("</b> 场");
        if (stats.get("avgScore") != null) {
            sb.append("　平均分 <b>").append(stats.get("avgScore")).append("</b>");
        }
        sb.append("<br/>投递：本周新增 <b>").append(intOf(stats.get("weekApplyCount"))).append("</b> 条");
        sb.append("　在途 <b>").append(intOf(stats.get("pipelineTotal"))).append("</b> 条");
        sb.append("<br/>停滞待跟进：<b>").append(intOf(stats.get("stalledCount"))).append("</b> 条");
        sb.append("</div>");
        return sb.toString();
    }

    /** 状态码 → 字典标签（标签单一来源是 sys_dict_data，避免在代码里重复维护文案） */
    private Map<String, Integer> mapStatusLabels(Map<String, Integer> byCode) {
        if (byCode.isEmpty()) {
            return byCode;
        }
        Map<String, String> labels = new HashMap<>();
        try {
            List<SysDictData> dict = dictDataMapper.selectDictDataByType("knows_apply_status");
            for (SysDictData d : dict) {
                labels.put(d.getDictValue(), d.getDictLabel());
            }
        } catch (Exception e) {
            log.warn("[周报] 读取状态字典失败，回退状态码: {}", e.getMessage());
        }
        Map<String, Integer> result = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : byCode.entrySet()) {
            result.put(labels.getOrDefault(e.getKey(), e.getKey()), e.getValue());
        }
        return result;
    }

    private String joinCounts(Map<String, Integer> counts) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (sb.length() > 0) {
                sb.append("、");
            }
            sb.append(e.getKey()).append(" ").append(e.getValue());
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private void updateReport(Long reportId, String status, String emailStatus, String report,
                              String statJson, Integer tokens, String errorMsg) {
        LambdaUpdateWrapper<KnowsWeeklyReport> wrapper = new LambdaUpdateWrapper<KnowsWeeklyReport>()
                .eq(KnowsWeeklyReport::getReportId, reportId)
                .set(KnowsWeeklyReport::getStatus, status)
                .set(KnowsWeeklyReport::getErrorMsg, errorMsg)
                .set(KnowsWeeklyReport::getModelName, modelName)
                .set(KnowsWeeklyReport::getUpdateTime, new Date());
        if (report != null) {
            wrapper.set(KnowsWeeklyReport::getReport, report);
        }
        if (statJson != null) {
            wrapper.set(KnowsWeeklyReport::getStatJson, statJson);
        }
        if (tokens != null) {
            wrapper.set(KnowsWeeklyReport::getTokenUsage, tokens);
        }
        if (emailStatus != null) {
            wrapper.set(KnowsWeeklyReport::getEmailStatus, emailStatus);
        }
        reportMapper.update(null, wrapper);
    }

    private void updateEmailStatus(Long reportId, String emailStatus) {
        reportMapper.update(null, new LambdaUpdateWrapper<KnowsWeeklyReport>()
                .eq(KnowsWeeklyReport::getReportId, reportId)
                .set(KnowsWeeklyReport::getEmailStatus, emailStatus)
                .set(KnowsWeeklyReport::getUpdateTime, new Date()));
    }

    private KnowsWeeklyReport requireOwned(Long reportId, Long userId) {
        if (reportId == null) {
            throw new ServiceException("周报ID不能为空");
        }
        KnowsWeeklyReport report = reportMapper.selectById(reportId);
        if (report == null) {
            throw new ServiceException("周报不存在");
        }
        if (!userId.equals(report.getUserId())) {
            throw new ServiceException("无权访问该周报");
        }
        return report;
    }

    private Date toDate(LocalDate date) {
        return Date.from(date.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    private LocalDate toLocalDate(Date date) {
        return date == null ? LocalDate.now() : date.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
    }

    private int intOf(Object val) {
        return val instanceof Number n ? n.intValue() : 0;
    }

    /** 周报文件名/范围内展示统一格式 */
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /** 保留给后续扩展（当前范围文案在 sendWeeklyMail 内拼装） */
    private String formatRange(LocalDate start, LocalDate end) {
        return start.format(DATE_FMT) + " ~ " + end.format(DATE_FMT);
    }
}
