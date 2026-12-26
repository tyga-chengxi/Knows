package com.ruoyi.knows.queue;

/**
 * M1 任务类型与默认策略常量（队列、Handler、业务发布者共用，避免魔法字符串）。
 */
public final class TaskTypes {

    /** 简历异步分析任务：幂等键 resume-analysis:{analysisId} */
    public static final String RESUME_ANALYSIS = "RESUME_ANALYSIS";
    /** 周报生成任务：幂等键 weekly-report:{weekKey}:{userId} */
    public static final String WEEKLY_REPORT = "WEEKLY_REPORT";

    /** 未指定时通用最大尝试次数 */
    public static final int DEFAULT_MAX_ATTEMPTS = 5;
    /** 简历分析与周报任务最大尝试次数 */
    public static final int BIZ_MAX_ATTEMPTS = 3;

    /** payload JSON 中的业务键（仅 ID/业务键，禁止正文与密钥） */
    public static final String PAYLOAD_ANALYSIS_ID = "analysisId";
    public static final String PAYLOAD_USER_ID = "userId";
    public static final String PAYLOAD_WEEK_KEY = "weekKey";

    private TaskTypes() {
    }

    /** 按任务类型推导默认 Stream；未知类型抛 IllegalArgumentException */
    public static TaskStream defaultStream(String taskType) {
        return switch (taskType == null ? "" : taskType) {
            case RESUME_ANALYSIS -> TaskStream.RESUME;
            case WEEKLY_REPORT -> TaskStream.WEEKLY;
            default -> throw new IllegalArgumentException("未知任务类型: " + taskType);
        };
    }

    /** 按任务类型取默认最大尝试次数（已知业务类型 3，未知类型回落 5） */
    public static int defaultMaxAttempts(String taskType) {
        if (taskType == null) {
            return DEFAULT_MAX_ATTEMPTS;
        }
        return switch (taskType) {
            case RESUME_ANALYSIS, WEEKLY_REPORT -> BIZ_MAX_ATTEMPTS;
            default -> DEFAULT_MAX_ATTEMPTS;
        };
    }
}
