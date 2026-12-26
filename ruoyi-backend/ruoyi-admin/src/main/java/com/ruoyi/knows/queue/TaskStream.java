package com.ruoyi.knows.queue;

/**
 * M1 任务流定义：每条业务链路对应一条 Redis Stream 与一个消费组。
 *
 * <p>键名固定为 {@code stream:task:<stream>}，死信键为
 * {@code stream:task:<stream>:dlq}；数据库任务状态为真源，Redis 仅作投递通道。</p>
 */
public enum TaskStream {

    /** 简历异步分析 */
    RESUME("stream:task:resume"),
    /** 周报按用户生成 */
    WEEKLY("stream:task:weekly"),
    /** M2 AI 回合任务流 */
    AI_TURN("stream:task:ai-turn"),
    /** M2 知识库异步切片入库/删除/重建流 */
    RAG_INGEST("stream:task:rag-ingest");

    private final String streamKey;

    TaskStream(String streamKey) {
        this.streamKey = streamKey;
    }

    /** Redis Stream 键 */
    public String streamKey() {
        return streamKey;
    }

    /** 死信 Stream 键 */
    public String dlqStreamKey() {
        return streamKey + ":dlq";
    }

    /** 按 Stream 保留名解析（RESUME / WEEKLY，忽略大小写） */
    public static TaskStream fromName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("任务流不能为空");
        }
        try {
            return TaskStream.valueOf(name.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("未知任务流: " + name);
        }
    }

    /** 按完整 Stream 键解析（如 stream:task:resume） */
    public static TaskStream fromStreamKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("任务流键不能为空");
        }
        String normalized = key.trim();
        for (TaskStream stream : values()) {
            if (stream.streamKey.equals(normalized)) {
                return stream;
            }
        }
        throw new IllegalArgumentException("未知任务流键: " + key);
    }
}
