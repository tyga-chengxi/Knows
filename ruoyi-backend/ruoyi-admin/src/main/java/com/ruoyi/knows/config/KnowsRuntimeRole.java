package com.ruoyi.knows.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Knows 双运行角色开关。
 *
 * <p>本地默认 all（worker 与定时任务均启用）；api profile 关闭二者；worker profile 启用二者。
 * 队列消费者据 {@link #isWorkerEnabled()} 决定是否启动，定时任务据
 * {@link #isScheduledEnabled()} 决定是否执行，避免 API 与 Worker 重复消费/重复调度。</p>
 */
@Component
public class KnowsRuntimeRole {

    private final boolean workerEnabled;
    private final boolean scheduledEnabled;

    public KnowsRuntimeRole(@Value("${knows.worker.enabled:true}") boolean workerEnabled,
                            @Value("${knows.worker.scheduled-enabled:true}") boolean scheduledEnabled) {
        this.workerEnabled = workerEnabled;
        this.scheduledEnabled = scheduledEnabled;
    }

    /** 是否启用任务队列消费者（worker 角色） */
    public boolean isWorkerEnabled() {
        return workerEnabled;
    }

    /** 是否启用 @Scheduled 定时任务 */
    public boolean isScheduledEnabled() {
        return scheduledEnabled;
    }

    /** 是否为纯 API 角色（不消费队列、不执行定时任务） */
    public boolean isApiOnly() {
        return !workerEnabled && !scheduledEnabled;
    }

    /** 人类可读角色摘要（用于启动日志） */
    public String describe() {
        if (isApiOnly()) {
            return "api";
        }
        if (workerEnabled && scheduledEnabled) {
            return "all-or-worker";
        }
        return "worker=" + workerEnabled + ",scheduled=" + scheduledEnabled;
    }
}
