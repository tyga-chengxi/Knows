package com.ruoyi.knows.task;

import com.ruoyi.knows.queue.TaskTypes;

/**
 * 简历异步分析任务常量与幂等键规则（发布者、处理器、测试共用）。
 */
public final class ResumeTaskConstants {

    public static final String BIZ_TYPE = TaskTypes.RESUME_ANALYSIS;
    public static final String TASK_KEY_PREFIX = "resume-analysis:";

    private ResumeTaskConstants() {
    }

    /** 首次提交/重新分析幂等键：resume-analysis:{analysisId} */
    public static String taskKey(Long analysisId) {
        if (analysisId == null || analysisId <= 0) {
            throw new IllegalArgumentException("analysisId 不合法");
        }
        return TASK_KEY_PREFIX + analysisId;
    }

    /** 手动重试失败分析的任务键（原任务已进终态，避免被 uk_task_key 吸收） */
    public static String retryTaskKey(Long analysisId, String retryToken) {
        if (retryToken == null || retryToken.isBlank()) {
            throw new IllegalArgumentException("retryToken 不能为空");
        }
        return taskKey(analysisId) + ":retry:" + retryToken.trim();
    }
}
