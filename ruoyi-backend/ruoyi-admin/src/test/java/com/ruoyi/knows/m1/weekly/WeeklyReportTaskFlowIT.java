package com.ruoyi.knows.m1.weekly;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.domain.KnowsNotifySetting;
import com.ruoyi.knows.domain.KnowsWeeklyReport;
import com.ruoyi.knows.m1.queue.AbstractM1QueueIT;
import com.ruoyi.knows.queue.TaskEnvelope;
import com.ruoyi.knows.queue.TaskStatus;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.queue.TaskView;
import com.ruoyi.knows.service.IKnowsNotifyService;
import com.ruoyi.knows.service.IKnowsWeeklyReportService;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.SessionFactory;
import com.ruoyi.knows.support.factories.TestUserFactory;
import com.ruoyi.knows.utils.WeeklyReportKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * L2 隔离库测试：周报按用户任务化入队幂等、消费生成/重复投递不重生成、关闭设置跳过与无数据口径。
 */
class WeeklyReportTaskFlowIT extends AbstractM1QueueIT {

    @Autowired
    private IKnowsWeeklyReportService weeklyReportService;
    @Autowired
    private IKnowsNotifyService notifyService;
    @Autowired
    private ChatModel chatModel;
    @Autowired
    private TestUserFactory userFactory;
    @Autowired
    private SessionFactory sessionFactory;
    @Autowired
    private SecurityTestSupport security;

    @BeforeEach
    void resetChatModel() {
        Mockito.reset(chatModel);
    }

    @Test
    void enqueueForAllEnabledIsIdempotentAndConsumerGeneratesReportOnce() {
        LoginUser activeUser = userFactory.createUser(4L);
        LoginUser noDataUser = userFactory.createUser(4L);
        enableWeeklySetting(activeUser, "active@example.com");
        enableWeeklySetting(noDataUser, "nodata@example.com");
        sessionFactory.createEnded(activeUser.getUserId());

        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(
                new Generation(new AssistantMessage("## 本周复盘\n### 薄弱知识点\n- 分布式事务\n- 索引下推")))));

        String weekKey = WeeklyReportKeys.weekKeyOf(LocalDate.now());
        int firstEnqueue = weeklyReportService.enqueueForAllEnabled();
        int secondEnqueue = weeklyReportService.enqueueForAllEnabled();
        assertThat(firstEnqueue).isEqualTo(2);
        assertThat(secondEnqueue).isEqualTo(2);

        String activeTaskKey = WeeklyReportKeys.reportTaskKey(weekKey, activeUser.getUserId());
        String noDataTaskKey = WeeklyReportKeys.reportTaskKey(weekKey, noDataUser.getUserId());
        TaskView activeTask = taskQueue.find(activeTaskKey).orElseThrow();
        TaskView noDataTask = taskQueue.find(noDataTaskKey).orElseThrow();

        // 同周重复触发被 uk_task_key 幂等吸收，每个用户仅一条任务与一条 Outbox
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_task WHERE task_type = ?", Long.class, TaskTypes.WEEKLY_REPORT))
                .isEqualTo(2L);
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_task_outbox WHERE task_key = ?", Long.class, activeTaskKey))
                .isEqualTo(1L);

        assertThat(outboxRelay.relayOnce()).isEqualTo(2);
        // 额外投递重复消息验证消费端与周报唯一键双保险幂等
        TaskEnvelope dup = new TaskEnvelope(activeTask.taskId(), activeTask.taskKey(),
                TaskTypes.WEEKLY_REPORT, activeTask.traceId(), 0);
        coreRedisTemplate.opsForStream().add(TaskStream.WEEKLY.streamKey(), envelopeCodec.toStreamFields(dup));

        drainStreamOnce(TaskStream.WEEKLY);

        assertThat(taskMapper.selectById(activeTask.taskId()).getStatus()).isEqualTo(TaskStatus.SUCCEEDED.name());
        assertThat(taskMapper.selectById(noDataTask.taskId()).getStatus()).isEqualTo(TaskStatus.SUCCEEDED.name());

        List<KnowsWeeklyReport> activeReports = weeklyReportService.listMine(activeUser.getUserId(), 10);
        assertThat(activeReports).hasSize(1);
        assertThat(activeReports.get(0).getStatus()).isEqualTo(IKnowsWeeklyReportService.ST_DONE);
        assertThat(activeReports.get(0).getWeekKey()).isEqualTo(weekKey);

        List<KnowsWeeklyReport> noDataReports = weeklyReportService.listMine(noDataUser.getUserId(), 10);
        assertThat(noDataReports).hasSize(1);
        assertThat(noDataReports.get(0).getStatus()).isEqualTo(IKnowsWeeklyReportService.ST_NO_DATA);

        // 对同一 weekKey 再次直接调用 generateForUser 保持幂等跳过
        assertThat(weeklyReportService.generateForUser(activeUser.getUserId(), weekKey)).isFalse();
    }

    @Test
    void disabledUserTaskSkipsGenerationWithoutSideEffects() {
        LoginUser user = userFactory.createUser(4L);
        enableWeeklySetting(user, "toggle@example.com");
        sessionFactory.createEnded(user.getUserId());

        weeklyReportService.enqueueForAllEnabled();
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);

        // 消费前用户关闭周报开关
        security.login(user);
        KnowsNotifySetting off = notifyService.getSetting(user.getUserId());
        off.setWeeklyEnabled("0");
        notifyService.saveSetting(off);
        security.logout();

        drainStreamOnce(TaskStream.WEEKLY);
        assertThat(weeklyReportService.listMine(user.getUserId(), 10)).isEmpty();
    }

    private void enableWeeklySetting(LoginUser user, String email) {
        security.login(user);
        KnowsNotifySetting setting = new KnowsNotifySetting();
        setting.setUserId(user.getUserId());
        setting.setWeeklyEnabled("1");
        setting.setReminderEnabled("0");
        setting.setEmailOverride(email);
        notifyService.saveSetting(setting);
        security.logout();
    }
}
