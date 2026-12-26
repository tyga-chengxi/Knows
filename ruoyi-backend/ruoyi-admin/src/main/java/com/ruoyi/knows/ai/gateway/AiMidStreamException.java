package com.ruoyi.knows.ai.gateway;

/**
 * 首 token 发出之后上游中断异常：网关严禁中途切换备用模型混答，
 * 调用方应将回合标记为 FAILED 并引导用户显式发起新回合重试。
 */
public class AiMidStreamException extends AiGatewayException {

    private final String provider;
    private final String model;
    private final int emittedChars;

    public AiMidStreamException(String message, String provider, String model, int emittedChars, Throwable cause) {
        super(CODE_MID_STREAM_FAILED, message, false, 502, cause);
        this.provider = provider == null ? "" : provider;
        this.model = model == null ? "" : model;
        this.emittedChars = Math.max(0, emittedChars);
    }

    public String getProvider() {
        return provider;
    }

    public String getModel() {
        return model;
    }

    public int getEmittedChars() {
        return emittedChars;
    }
}
