package com.ruoyi.knows.queue;

/**
 * M1 任务类型与默认策略常量（队列、Handler、业务发布者共用，避免魔法字符串）。
 */
public final class TaskTypes {

    /** 简历异步分析任务：幂等键 resume-analysis:{analysisId} */
    public static final String RESUME_ANALYSIS = "RESUME_ANALYSIS";
    /** 周报生成任务：幂等键 weekly-report:{weekKey}:{userId} */
    public static final String WEEKLY_REPORT = "WEEKLY_REPORT";
    /** M2 AI 对话回合任务：幂等键 ai-turn:{turnId} */
    public static final String AI_TURN = "AI_TURN";
    /** M2 知识库异步解析切片入库任务：幂等键 rag-ingest:{docId}:v{version} */
    public static final String RAG_INGEST = "RAG_INGEST";
    /** M2 知识库删除向量清理任务：幂等键 rag-delete:{docId} */
    public static final String RAG_DELETE = "RAG_DELETE";
    /** M2 知识库全量版本化重建任务：幂等键 rag-reindex:{collectionName} */
    public static final String RAG_REINDEX = "RAG_REINDEX";

    /** 未指定时通用最大尝试次数 */
    public static final int DEFAULT_MAX_ATTEMPTS = 5;
    /** 简历分析、周报与 RAG 入库/重建任务最大尝试次数 */
    public static final int BIZ_MAX_ATTEMPTS = 3;
    /** AI 对话回合最大尝试次数（仅 1 次：首 token 前降级在网关内完成，失败由用户显式新回合重试） */
    public static final int TURN_MAX_ATTEMPTS = 1;

    /** payload JSON 中的业务键（仅 ID/业务键，禁止正文与密钥） */
    public static final String PAYLOAD_ANALYSIS_ID = "analysisId";
    public static final String PAYLOAD_USER_ID = "userId";
    public static final String PAYLOAD_WEEK_KEY = "weekKey";
    public static final String PAYLOAD_TURN_ID = "turnId";
    public static final String PAYLOAD_DOC_ID = "docId";
    public static final String PAYLOAD_COLLECTION = "collectionName";

    private TaskTypes() {
    }

    /** 按任务类型推导默认 Stream；未知类型抛 IllegalArgumentException */
    public static TaskStream defaultStream(String taskType) {
        return switch (taskType == null ? "" : taskType) {
            case RESUME_ANALYSIS -> TaskStream.RESUME;
            case WEEKLY_REPORT -> TaskStream.WEEKLY;
            case AI_TURN -> TaskStream.AI_TURN;
            case RAG_INGEST, RAG_DELETE, RAG_REINDEX -> TaskStream.RAG_INGEST;
            default -> throw new IllegalArgumentException("未知任务类型: " + taskType);
        };
    }

    /** 按任务类型取默认最大尝试次数（AI 回合 1，常规业务 3，删除清理/未知回落 5） */
    public static int defaultMaxAttempts(String taskType) {
        if (taskType == null) {
            return DEFAULT_MAX_ATTEMPTS;
        }
        return switch (taskType) {
            case AI_TURN -> TURN_MAX_ATTEMPTS;
            case RESUME_ANALYSIS, WEEKLY_REPORT, RAG_INGEST, RAG_REINDEX -> BIZ_MAX_ATTEMPTS;
            default -> DEFAULT_MAX_ATTEMPTS;
        };
    }
}
