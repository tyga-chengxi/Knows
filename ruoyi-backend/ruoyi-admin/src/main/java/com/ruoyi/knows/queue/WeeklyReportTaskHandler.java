package com.ruoyi.knows.queue;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.knows.service.IKnowsWeeklyReportService;
import com.ruoyi.knows.utils.WeeklyReportKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 周报生成任务处理器：按 payload 中的 userId/weekKey 重新查库并调用生成服务，
 * 不依赖提交线程的 SecurityUtils/ThreadLocal；幂等由 (user_id, week_key) 唯一键保证。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WeeklyReportTaskHandler implements TaskHandler {

    private final IKnowsWeeklyReportService weeklyReportService;

    @Override
    public String taskType() {
        return TaskTypes.WEEKLY_REPORT;
    }

    @Override
    public void handle(TaskContext ctx) throws Exception {
        if (ctx == null) {
            throw new TaskPermanentException("任务上下文不能为空");
        }
        if (ctx.isCancelled()) {
            log.info("[周报任务] 任务已取消 taskId={}", ctx.taskId());
            return;
        }
        Long userId = ctx.userId();
        String weekKey = null;
        try {
            JSONObject payload = ctx.payload() == null || ctx.payload().isBlank()
                    ? new JSONObject() : JSON.parseObject(ctx.payload());
            if (userId == null && payload != null) {
                userId = payload.getLong(TaskTypes.PAYLOAD_USER_ID);
            }
            if (payload != null) {
                weekKey = payload.getString(TaskTypes.PAYLOAD_WEEK_KEY);
            }
        } catch (Exception e) {
            throw new TaskPermanentException("周报任务载荷解析失败", e);
        }
        if (userId == null || userId <= 0) {
            throw new TaskPermanentException("周报任务缺少有效 userId");
        }
        if (weekKey == null || weekKey.isBlank()) {
            throw new TaskPermanentException("周报任务缺少 weekKey");
        }
        try {
            WeeklyReportKeys.reportTaskKey(weekKey, userId);
        } catch (IllegalArgumentException e) {
            throw new TaskPermanentException("周报任务 weekKey 非法: " + weekKey, e);
        }
        try {
            boolean generated = weeklyReportService.generateForUser(userId, weekKey.trim());
            log.info("[周报任务] 执行完成 taskId={} userId={} weekKey={} generated={}",
                    ctx.taskId(), userId, weekKey.trim(), generated);
        } catch (IllegalArgumentException e) {
            throw new TaskPermanentException(e.getMessage(), e);
        } catch (Exception e) {
            throw new TaskRetryableException("周报生成失败: " + e.getMessage(), e);
        }
    }
}
