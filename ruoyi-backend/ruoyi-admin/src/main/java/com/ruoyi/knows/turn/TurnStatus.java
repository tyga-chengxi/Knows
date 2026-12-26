package com.ruoyi.knows.turn;

import java.util.Locale;

/**
 * M2 AI 对话回合状态（与 knows_chat_turn.status 对齐）。
 *
 * <p>仅 {@link #QUEUED}/{@link #RUNNING} 为活跃态；{@link #SUCCEEDED}/{@link #FAILED}/{@link #CANCELLED}
 * 为终态，终态不可逆。</p>
 */
public enum TurnStatus {

    /** 已入队，等待 worker 消费 */
    QUEUED,
    /** worker 正在执行生成 */
    RUNNING,
    /** 正常完成（终态） */
    SUCCEEDED,
    /** 执行失败（终态，用户可发起新回合重试） */
    FAILED,
    /** 已被用户显式取消（终态） */
    CANCELLED;

    public boolean isTerminal() {
        return this == SUCCEEDED || this == FAILED || this == CANCELLED;
    }

    public boolean isActive() {
        return this == QUEUED || this == RUNNING;
    }

    public static TurnStatus parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("回合状态不能为空");
        }
        try {
            return TurnStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("未知回合状态: " + raw);
        }
    }
}
