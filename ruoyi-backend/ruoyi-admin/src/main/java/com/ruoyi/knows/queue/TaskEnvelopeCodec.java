package com.ruoyi.knows.queue;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * M1 任务信封编解码：Outbox payload 用 JSON，Stream 消息用扁平字段。
 * 畸形消息统一抛 {@link TaskPermanentException} 走 DLQ。
 */
@Component
public class TaskEnvelopeCodec {

    public static final String FIELD_TASK_ID = "taskId";
    public static final String FIELD_TASK_KEY = "taskKey";
    public static final String FIELD_TASK_TYPE = "taskType";
    public static final String FIELD_TRACE_ID = "traceId";
    public static final String FIELD_ATTEMPT_NO = "attemptNo";
    private static final String FIELD_PAYLOAD = "payload";
    private static final String FIELD_ENVELOPE = "envelope";

    private final ObjectMapper objectMapper;

    public TaskEnvelopeCodec() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        this.objectMapper = mapper;
    }

    public String encode(TaskEnvelope envelope) {
        TaskEnvelope valid = validate(envelope);
        try {
            return objectMapper.writeValueAsString(valid);
        } catch (Exception e) {
            throw new IllegalArgumentException("任务信封编码失败", e);
        }
    }

    public TaskEnvelope decode(String json) {
        if (json == null || json.isBlank()) {
            throw new TaskPermanentException("任务信封为空");
        }
        try {
            return validate(objectMapper.readValue(json, TaskEnvelope.class));
        } catch (TaskPermanentException e) {
            throw e;
        } catch (Exception e) {
            throw new TaskPermanentException("任务信封解析失败", e);
        }
    }

    public Map<String, String> toStreamFields(TaskEnvelope envelope) {
        TaskEnvelope valid = validate(envelope);
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put(FIELD_TASK_ID, String.valueOf(valid.taskId()));
        fields.put(FIELD_TASK_KEY, valid.taskKey());
        fields.put(FIELD_TASK_TYPE, valid.taskType());
        fields.put(FIELD_TRACE_ID, valid.traceId() == null ? "" : valid.traceId());
        fields.put(FIELD_ATTEMPT_NO, String.valueOf(valid.attemptNo()));
        return fields;
    }

    public TaskEnvelope decode(Map<String, String> fields) {
        if (fields == null || fields.isEmpty()) {
            throw new TaskPermanentException("任务信封字段为空");
        }
        String payload = fields.get(FIELD_PAYLOAD);
        if (payload == null || payload.isBlank()) {
            payload = fields.get(FIELD_ENVELOPE);
        }
        if (payload != null && !payload.isBlank()) {
            return decode(payload);
        }
        try {
            String taskIdRaw = require(fields, FIELD_TASK_ID);
            String taskKey = require(fields, FIELD_TASK_KEY);
            String taskType = require(fields, FIELD_TASK_TYPE);
            String traceRaw = fields.get(FIELD_TRACE_ID);
            String attemptRaw = fields.get(FIELD_ATTEMPT_NO);
            Long taskId = Long.valueOf(taskIdRaw);
            int attemptNo = attemptRaw == null || attemptRaw.isBlank() ? 0 : Integer.parseInt(attemptRaw.trim());
            return validate(new TaskEnvelope(taskId, taskKey, taskType,
                    traceRaw == null ? "" : traceRaw.trim(), attemptNo));
        } catch (TaskPermanentException e) {
            throw e;
        } catch (Exception e) {
            throw new TaskPermanentException("任务信封字段解析失败", e);
        }
    }

    private static String require(Map<String, String> fields, String key) {
        String value = fields.get(key);
        if (value == null || value.isBlank()) {
            throw new TaskPermanentException("任务信封缺少字段: " + key);
        }
        return value.trim();
    }

    private static TaskEnvelope validate(TaskEnvelope envelope) {
        if (envelope == null) {
            throw new TaskPermanentException("任务信封不能为空");
        }
        if (envelope.taskId() == null || envelope.taskId() <= 0) {
            throw new TaskPermanentException("任务信封 taskId 非法");
        }
        if (envelope.taskKey() == null || envelope.taskKey().isBlank()) {
            throw new TaskPermanentException("任务信封 taskKey 为空");
        }
        if (envelope.taskType() == null || envelope.taskType().isBlank()) {
            throw new TaskPermanentException("任务信封 taskType 为空");
        }
        return new TaskEnvelope(envelope.taskId(), envelope.taskKey().trim(),
                envelope.taskType().trim(), envelope.traceId(), envelope.attemptNo());
    }
}
