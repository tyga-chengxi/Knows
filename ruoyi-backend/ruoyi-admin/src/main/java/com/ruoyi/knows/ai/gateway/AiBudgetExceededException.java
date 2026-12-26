package com.ruoyi.knows.ai.gateway;

/**
 * 平台级 AI 成本预算超限异常（独立于 sys_role 角色配额，语义状态码 HTTP 429）。
 */
public class AiBudgetExceededException extends AiGatewayException {

    private final String window;
    private final long usedMicros;
    private final long limitMicros;

    public AiBudgetExceededException(String window, long usedMicros, long limitMicros) {
        super(CODE_BUDGET_EXCEEDED, "平台 AI 成本预算已达上限，请稍后再试", false, 429);
        this.window = window == null ? "daily" : window;
        this.usedMicros = Math.max(0L, usedMicros);
        this.limitMicros = Math.max(0L, limitMicros);
    }

    public String getWindow() {
        return window;
    }

    public long getUsedMicros() {
        return usedMicros;
    }

    public long getLimitMicros() {
        return limitMicros;
    }
}
