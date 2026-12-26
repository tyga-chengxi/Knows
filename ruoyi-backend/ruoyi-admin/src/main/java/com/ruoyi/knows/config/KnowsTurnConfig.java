package com.ruoyi.knows.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * M2 回合任务化、可续传 SSE 与小程序轮询配置（绑定 knows.turn.*）。
 */
@Configuration
@ConfigurationProperties(prefix = "knows.turn")
@Data
public class KnowsTurnConfig {

    /** SSE 具名心跳间隔（毫秒，默认 15s） */
    private long heartbeatMs = 15_000L;
    /** SSE 订阅最大空闲/连接时长（毫秒，默认 5min） */
    private long sseTimeoutMs = 300_000L;
    /** 单 API 实例最大并发 SSE 订阅数 */
    private int maxSsePerInstance = 300;
    /** 单用户最大并发 SSE 订阅数 */
    private int maxSsePerUser = 3;
    /** Redis Stream 热缓冲过期时间（秒，默认 1h） */
    private long streamTtlSeconds = 3600L;
    /** 单回合 Redis Stream 最大保留事件数 */
    private long streamMaxLen = 500L;
    /** knows_turn_event 表历史保留天数（默认 7 天） */
    private int eventRetentionDays = 7;
    /** delta 合并刷盘时间窗口（毫秒） */
    private long deltaFlushMs = 50L;
    /** delta 合并刷盘字符阈值 */
    private int deltaFlushChars = 32;
}
