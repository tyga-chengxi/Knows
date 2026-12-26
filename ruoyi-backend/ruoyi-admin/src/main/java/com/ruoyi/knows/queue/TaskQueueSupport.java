package com.ruoyi.knows.queue;

import com.ruoyi.knows.common.logging.TraceIds;
import com.ruoyi.knows.config.KnowsQueueConfig;
import com.ruoyi.knows.domain.KnowsTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * M1 队列公共支撑：消息字段转换、错误摘要、DLQ 投递与 XACK 等无状态工具，
 * 由消费者与恢复流程共用，避免日志/确认逻辑散落。
 */
final class TaskQueueSupport {

    private static final Logger log = LoggerFactory.getLogger(TaskQueueSupport.class);
    static final int ERROR_MAX_LENGTH = 500;
    private static final int WORKER_ID_MAX_LENGTH = 100;

    private TaskQueueSupport() {
    }

    static Map<String, String> toFieldMap(MapRecord<String, Object, Object> record) {
        Map<String, String> fields = new LinkedHashMap<>();
        Map<Object, Object> value = record == null ? null : record.getValue();
        if (value != null) {
            for (Map.Entry<Object, Object> entry : value.entrySet()) {
                if (entry.getKey() == null) {
                    continue;
                }
                fields.put(String.valueOf(entry.getKey()),
                        entry.getValue() == null ? null : String.valueOf(entry.getValue()));
            }
        }
        return fields;
    }

    static boolean isBusyGroup(Throwable error) {
        return containsMessageToken(error, "BUSYGROUP");
    }

    static boolean isNoGroup(Throwable error) {
        return containsMessageToken(error, "NOGROUP");
    }

    private static boolean containsMessageToken(Throwable error, String token) {
        Throwable current = error;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.toUpperCase(Locale.ROOT).contains(token)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    static boolean isTerminal(KnowsTask task) {
        try {
            return TaskStatus.parse(task.getStatus()).isTerminal();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static String resolveTraceId(TaskEnvelope envelope, KnowsTask task) {
        String traceId = envelope == null ? null : TraceIds.normalize(envelope.traceId());
        if (traceId == null && task != null) {
            traceId = TraceIds.normalize(task.getTraceId());
        }
        return traceId != null ? traceId : TraceIds.generate();
    }

    static String summarize(Throwable error) {
        if (error == null) {
            return "";
        }
        String message = error.getMessage();
        String raw = error.getClass().getSimpleName()
                + (message == null || message.isBlank() ? "" : ": " + message);
        return truncate(raw);
    }

    static String summarize(String error) {
        return truncate(error == null ? "" : error);
    }

    private static String truncate(String raw) {
        String flat = raw.replace('\r', ' ').replace('\n', ' ').trim();
        return flat.length() <= ERROR_MAX_LENGTH ? flat : flat.substring(0, ERROR_MAX_LENGTH);
    }

    static boolean sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    static void restoreMdc(String previousTrace, String previousTaskId) {
        if (previousTrace == null) {
            MDC.remove(TraceIds.MDC_KEY);
        } else {
            MDC.put(TraceIds.MDC_KEY, previousTrace);
        }
        if (previousTaskId == null) {
            MDC.remove("taskId");
        } else {
            MDC.put("taskId", previousTaskId);
        }
    }

    static String groupName(KnowsQueueConfig config) {
        String group = config == null ? null : config.getGroup();
        return group == null || group.isBlank() ? "knows-worker" : group.trim();
    }

    static String consumerName(KnowsQueueConfig config) {
        String name = config == null ? null : config.getConsumerName();
        if (name == null || name.isBlank()) {
            name = KnowsQueueConfig.defaultConsumerName();
        }
        name = name.trim();
        return name.length() > WORKER_ID_MAX_LENGTH ? name.substring(0, WORKER_ID_MAX_LENGTH) : name;
    }

    static long leaseTtlMs(KnowsQueueConfig config) {
        long ttl = config != null && config.getLease() != null ? config.getLease().getTtlMs() : 120000L;
        return ttl > 0 ? ttl : 120000L;
    }

    static void sendDlqBestEffort(StringRedisTemplate coreTemplate, TaskStream stream,
                                  Map<String, String> fields, Throwable error) {
        if (coreTemplate == null || stream == null) {
            return;
        }
        try {
            Map<String, String> body = new LinkedHashMap<>();
            if (fields != null) {
                body.putAll(fields);
            }
            body.put("error", error == null ? "" : summarize(error));
            body.put("dlqAt", String.valueOf(System.currentTimeMillis()));
            coreTemplate.opsForStream().add(stream.dlqStreamKey(), body);
        } catch (Exception e) {
            log.error("DLQ 投递失败（数据库状态为真源）: dlq={}, err={}", stream.dlqStreamKey(), e.toString());
        }
    }

    static void acknowledge(StringRedisTemplate coreTemplate, String streamKey, String group, String recordId) {
        if (coreTemplate == null || recordId == null || recordId.isBlank()) {
            return;
        }
        try {
            coreTemplate.opsForStream().acknowledge(streamKey, group, recordId);
        } catch (Exception e) {
            log.warn("XACK 失败，留待恢复流程清理: stream={}, recordId={}, err={}", streamKey, recordId, e.toString());
        }
    }

    static void ensureGroup(StringRedisTemplate coreTemplate, String streamKey, String group) {
        try {
            coreTemplate.opsForStream().createGroup(streamKey, ReadOffset.from("0-0"), group);
        } catch (Exception e) {
            if (!isBusyGroup(e)) {
                throw e instanceof RuntimeException ? (RuntimeException) e : new IllegalStateException(e);
            }
        }
    }

    static TaskContext buildContext(KnowsTask task, int attemptNo, String traceId,
                                    String workerId, BooleanSupplier cancellationCheck) {
        return TaskContext.builder()
                .taskId(task.getTaskId())
                .taskKey(task.getTaskKey())
                .taskType(task.getTaskType())
                .stream(TaskStream.fromStreamKey(task.getStreamKey()))
                .bizType(task.getBizType())
                .bizId(task.getBizId())
                .userId(task.getUserId())
                .payload(task.getPayload())
                .traceId(traceId)
                .attemptCount(attemptNo)
                .maxAttempts(task.getMaxAttempts() == null ? TaskTypes.DEFAULT_MAX_ATTEMPTS : task.getMaxAttempts())
                .workerId(workerId)
                .cancellationCheck(cancellationCheck)
                .build();
    }
}
