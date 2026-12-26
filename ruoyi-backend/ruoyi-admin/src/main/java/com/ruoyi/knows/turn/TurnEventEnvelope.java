package com.ruoyi.knows.turn;

import java.util.Map;

/**
 * M2 回合事件统一信封（Redis Stream 热缓冲、knows_turn_event、SSE data 帧与轮询列表共用）。
 *
 * <p>{@code seq} 在同一 {@code turnId} 内从 1 开始单调递增，客户端按 {@code (turnId, seq)} 去重与续传。</p>
 */
public record TurnEventEnvelope(
        Long turnId,
        int seq,
        int schemaVersion,
        String type,
        Map<String, Object> payload,
        long timestampMs
) {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    public TurnEventEnvelope {
        if (turnId == null || turnId <= 0) {
            throw new IllegalArgumentException("turnId 必须为正整数");
        }
        if (seq < 0) {
            throw new IllegalArgumentException("seq 不能为负数");
        }
        schemaVersion = schemaVersion <= 0 ? CURRENT_SCHEMA_VERSION : schemaVersion;
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("事件 type 不能为空");
        }
        payload = payload == null ? Map.of() : Map.copyOf(payload);
        timestampMs = timestampMs <= 0L ? System.currentTimeMillis() : timestampMs;
    }

    public static TurnEventEnvelope of(Long turnId, int seq, TurnEventType type, Map<String, Object> payload) {
        return new TurnEventEnvelope(turnId, seq, CURRENT_SCHEMA_VERSION,
                type.eventName(), payload, System.currentTimeMillis());
    }
}
