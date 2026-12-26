package com.ruoyi.knows.config;

import com.ruoyi.knows.queue.TaskBackoffPolicy;
import com.ruoyi.knows.queue.TaskStream;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * M1 任务队列配置（绑定 knows.queue.*）。
 *
 * <p>消费者名缺省取 HOSTNAME 或 worker 加随机后缀，支持水平扩副本不冲突；
 * 流并发度按 {@link TaskStream} 解析，缺省 resume=2、weekly=1。</p>
 */
@Configuration
@ConfigurationProperties(prefix = "knows.queue")
@Data
public class KnowsQueueConfig {

    /** Redis Stream 消费组名 */
    private String group = "knows-worker";
    /** 消费者名（worker 标识） */
    private String consumerName = defaultConsumerName();
    /** 单次 XREADGROUP 读取条数 */
    private int batchSize = 10;
    /** 单次 XREADGROUP 阻塞毫秒 */
    private long blockMs = 2000L;

    private Relay relay = new Relay();
    private Recovery recovery = new Recovery();
    private Lease lease = new Lease();
    private Retry retry = new Retry();
    private Map<String, StreamSettings> streams = new LinkedHashMap<>();

    /** 退避策略 Bean（与队列共享同一份 retry 配置） */
    @Bean
    public TaskBackoffPolicy taskBackoffPolicy() {
        Retry r = retry == null ? new Retry() : retry;
        return new TaskBackoffPolicy(r.getBaseDelayMs(), r.getMaxDelayMs(), r.getJitterRatio());
    }

    public String resolvedGroup() {
        return group == null || group.isBlank() ? "knows-worker" : group.trim();
    }

    public String getConsumerName() {
        if (consumerName == null || consumerName.isBlank()) {
            consumerName = defaultConsumerName();
        }
        return consumerName;
    }

    /** 解析指定流在当前 worker 内的消费并发度 */
    public int resolveConcurrency(TaskStream stream) {
        if (stream == null) {
            return 1;
        }
        if (streams != null) {
            StreamSettings settings = streams.get(stream.name().toLowerCase(Locale.ROOT));
            if (settings == null) {
                settings = streams.get(stream.name());
            }
            if (settings == null) {
                for (StreamSettings candidate : streams.values()) {
                    if (candidate != null && stream.streamKey().equals(candidate.getKey())) {
                        settings = candidate;
                        break;
                    }
                }
            }
            if (settings != null && settings.getConcurrency() > 0) {
                return settings.getConcurrency();
            }
        }
        return stream == TaskStream.RESUME ? 2 : 1;
    }

    public static String defaultConsumerName() {
        String host = System.getenv("HOSTNAME");
        String prefix = host == null || host.isBlank() ? "worker" : host.trim();
        return prefix + "-" + UUID.randomUUID().toString().replace("-", "");
    }

    @Data
    public static class Relay {
        private long intervalMs = 2000L;
        private int batchSize = 50;
        private int maxRetries = 5;
        private long retryDelayMs = 5000L;
    }

    @Data
    public static class Recovery {
        private long intervalMs = 10000L;
        private int batchSize = 50;
        private long pendingMinIdleMs = 90000L;
    }

    @Data
    public static class Lease {
        private long ttlMs = 120000L;
        private long renewIntervalMs = 30000L;
    }

    @Data
    public static class Retry {
        private long baseDelayMs = 30000L;
        private long maxDelayMs = 600000L;
        private double jitterRatio = 0.1d;
        private int defaultMaxAttempts = 5;
    }

    @Data
    public static class StreamSettings {
        private String key;
        private int concurrency;
    }
}
