package com.ruoyi.knows.turn;

import java.util.Locale;

/**
 * M2 回合事件类型（Web 可续传 SSE 与小程序自适应轮询共用同一协议）。
 */
public enum TurnEventType {

    TURN_STARTED("turn.started", false),
    INTENT("intent", false),
    CITATION("citation", false),
    DELTA("delta", false),
    SCORE("score", false),
    USAGE("usage", false),
    HEARTBEAT("heartbeat", false),
    ERROR("error", true),
    DONE("done", true);

    private final String eventName;
    private final boolean terminal;

    TurnEventType(String eventName, boolean terminal) {
        this.eventName = eventName;
        this.terminal = terminal;
    }

    /** 对外 SSE event 名称及 JSON 协议 type 字段 */
    public String eventName() {
        return eventName;
    }

    /** 是否为终态事件（done / error），每回合终态逻辑唯一 */
    public boolean isTerminal() {
        return terminal;
    }

    public static TurnEventType fromEventName(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("回合事件类型不能为空");
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (TurnEventType type : values()) {
            if (type.eventName.equals(normalized) || type.name().equalsIgnoreCase(normalized)) {
                return type;
            }
        }
        throw new IllegalArgumentException("未知回合事件类型: " + raw);
    }
}
