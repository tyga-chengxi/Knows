package com.ruoyi.knows.m1.queue;

import com.ruoyi.knows.config.KnowsLockNames;
import com.ruoyi.knows.queue.TaskContext;
import com.ruoyi.knows.queue.TaskHandler;
import com.ruoyi.knows.queue.TaskHandlerRegistry;
import com.ruoyi.knows.queue.TaskPermanentException;
import com.ruoyi.knows.queue.TaskStatus;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.queue.TaskSubmitRequest;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.utils.WeeklyReportKeys;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L1 零库单测：任务状态与取消规则、Handler 注册表、ShedLock 锁名唯一性及周报 ISO 周键规则。
 */
class TaskStateRulesTest {

    @Test
    void taskStatusTerminalAndCancellableBoundaries() {
        assertThat(TaskStatus.SUCCEEDED.isTerminal()).isTrue();
        assertThat(TaskStatus.FAILED.isTerminal()).isTrue();
        assertThat(TaskStatus.CANCELLED.isTerminal()).isTrue();

        assertThat(TaskStatus.QUEUED.isTerminal()).isFalse();
        assertThat(TaskStatus.RUNNING.isTerminal()).isFalse();
        assertThat(TaskStatus.RETRY_WAIT.isTerminal()).isFalse();

        assertThat(TaskStatus.QUEUED.isCancellable()).isTrue();
        assertThat(TaskStatus.RETRY_WAIT.isCancellable()).isTrue();
        assertThat(TaskStatus.RUNNING.isCancellable()).isFalse();
        assertThat(TaskStatus.SUCCEEDED.isCancellable()).isFalse();
        assertThat(TaskStatus.FAILED.isCancellable()).isFalse();
        assertThat(TaskStatus.CANCELLED.isCancellable()).isFalse();

        assertThat(TaskStatus.parse(" retry_wait ")).isEqualTo(TaskStatus.RETRY_WAIT);
        assertThatThrownBy(() -> TaskStatus.parse("UNKNOWN")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TaskStatus.parse(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void taskStreamAndSubmitRequestDefaults() {
        assertThat(TaskStream.RESUME.streamKey()).isEqualTo("stream:task:resume");
        assertThat(TaskStream.RESUME.dlqStreamKey()).isEqualTo("stream:task:resume:dlq");
        assertThat(TaskStream.WEEKLY.streamKey()).isEqualTo("stream:task:weekly");
        assertThat(TaskStream.fromStreamKey("stream:task:weekly")).isEqualTo(TaskStream.WEEKLY);
        assertThat(TaskStream.fromName("resume")).isEqualTo(TaskStream.RESUME);
        assertThatThrownBy(() -> TaskStream.fromStreamKey("stream:task:unknown"))
                .isInstanceOf(IllegalArgumentException.class);

        TaskSubmitRequest req = TaskSubmitRequest.builder()
                .taskKey("resume-analysis:101")
                .taskType(TaskTypes.RESUME_ANALYSIS)
                .userId(5L)
                .build();
        assertThat(req.stream()).isEqualTo(TaskStream.RESUME);
        assertThat(req.maxAttempts()).isEqualTo(TaskTypes.BIZ_MAX_ATTEMPTS);
        assertThat(req.payload()).isEqualTo("{}");
        assertThat(req.traceId()).isNotBlank();
    }

    @Test
    void handlerRegistryRejectsDuplicatesAndUnknownTypesBecomePermanentFailure() {
        TaskHandlerRegistry registry = new TaskHandlerRegistry();
        TaskHandler sample = new StubHandler(TaskTypes.RESUME_ANALYSIS);
        registry.register(sample);

        assertThat(registry.require(TaskTypes.RESUME_ANALYSIS)).isSameAs(sample);
        assertThat(registry.registeredTypes()).containsExactly(TaskTypes.RESUME_ANALYSIS);

        assertThatThrownBy(() -> registry.register(new StubHandler(TaskTypes.RESUME_ANALYSIS)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> registry.require("NON_EXISTENT_TYPE"))
                .isInstanceOf(TaskPermanentException.class);
    }

    @Test
    void shedLockNamesAreGloballyUniqueAndFitSchemaLength() {
        Set<String> unique = new HashSet<>(KnowsLockNames.ALL);
        assertThat(KnowsLockNames.ALL).hasSize(6);
        assertThat(unique).hasSize(KnowsLockNames.ALL.size());
        for (String name : KnowsLockNames.ALL) {
            assertThat(name).isNotBlank();
            assertThat(name.length()).isLessThanOrEqualTo(64);
        }
    }

    @Test
    void weeklyReportKeysFollowIsoWeekAcrossYearBoundaries() {
        // 2025-12-29 是周一且所在周包含 2026-01-01（ISO 2026-W01）
        assertThat(WeeklyReportKeys.weekKeyOf(LocalDate.of(2025, 12, 29))).isEqualTo("2026-W01");
        assertThat(WeeklyReportKeys.weekKeyOf(LocalDate.of(2026, 1, 1))).isEqualTo("2026-W01");
        assertThat(WeeklyReportKeys.weekKeyOf(LocalDate.of(2026, 1, 4))).isEqualTo("2026-W01");
        assertThat(WeeklyReportKeys.weekKeyOf(LocalDate.of(2026, 1, 5))).isEqualTo("2026-W02");

        LocalDate start = WeeklyReportKeys.weekStartOf("2026-W01");
        LocalDate end = WeeklyReportKeys.weekEndOf("2026-W01");
        assertThat(start).isEqualTo(LocalDate.of(2025, 12, 29));
        assertThat(start.getDayOfWeek()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(end).isEqualTo(LocalDate.of(2026, 1, 4));
        assertThat(end.getDayOfWeek()).isEqualTo(DayOfWeek.SUNDAY);

        assertThat(WeeklyReportKeys.reportTaskKey("2026-W52", 18L))
                .isEqualTo("weekly-report:2026-W52:18");
        assertThatThrownBy(() -> WeeklyReportKeys.weekStartOf("2026-W99"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WeeklyReportKeys.reportTaskKey("bad-week", 18L))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> WeeklyReportKeys.reportTaskKey("2026-W01", 0L))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private record StubHandler(String taskType) implements TaskHandler {
        @Override
        public void handle(TaskContext ctx) {
            // no-op
        }
    }
}
