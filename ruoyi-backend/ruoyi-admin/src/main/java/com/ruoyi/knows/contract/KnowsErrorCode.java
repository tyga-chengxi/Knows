package com.ruoyi.knows.contract;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Knows 统一错误码枚举（由 scripts/generate-contracts.mjs 从 contracts/errors.yaml 自动生成，严禁手改）。
 *
 * <p>目录版本：v1</p>
 */
public enum KnowsErrorCode {

    VALIDATION_FAILED("VALIDATION_FAILED", 400, "client", false, false, "请求参数不合法，请检查输入后重试"),
    AUTH_REQUIRED("AUTH_REQUIRED", 401, "auth", false, false, "登录状态已失效，请重新登录"),
    AUTH_TOKEN_EXPIRED("AUTH_TOKEN_EXPIRED", 401, "auth", true, false, "登录凭证已过期，正在尝试刷新会话"),
    AUTH_SESSION_REVOKED("AUTH_SESSION_REVOKED", 401, "auth", false, false, "当前设备登录态已被撤销，请重新登录"),
    AUTH_REFRESH_REPLAY("AUTH_REFRESH_REPLAY", 401, "auth", false, true, "检测到会话异常续期，已安全下线，请重新登录"),
    AUTH_AUDIENCE_MISMATCH("AUTH_AUDIENCE_MISMATCH", 403, "auth", false, true, "当前端凭证无权访问该接口"),
    AUTH_SMS_RATE_LIMITED("AUTH_SMS_RATE_LIMITED", 429, "auth", true, false, "验证码发送过于频繁，请稍后再试"),
    AUTH_SMS_CODE_INVALID("AUTH_SMS_CODE_INVALID", 400, "auth", false, false, "短信验证码错误或已过期，请重新获取"),
    AUTH_PHONE_CONFLICT("AUTH_PHONE_CONFLICT", 409, "auth", false, false, "该手机号已被其他账号绑定"),
    AUTH_EXTERNAL_BOUND("AUTH_EXTERNAL_BOUND", 409, "auth", false, false, "该外部身份已绑定其他账号，请先解绑"),
    PERM_DENIED("PERM_DENIED", 403, "permission", false, false, "没有权限执行该操作，请联系管理员授权"),
    RESOURCE_NOT_FOUND("RESOURCE_NOT_FOUND", 404, "client", false, false, "请求的资源不存在或已删除"),
    RATE_LIMITED("RATE_LIMITED", 429, "client", true, false, "请求过于频繁，请稍后再试"),
    QUOTA_EXCEEDED("QUOTA_EXCEEDED", 403, "quota", false, false, "当前角色使用配额已达上限，请明日或下月再试"),
    TURN_CONFLICT("TURN_CONFLICT", 409, "turn", true, false, "当前会话已有正在生成的回复，请等待完成或先停止生成"),
    TURN_CANCELLED("TURN_CANCELLED", 499, "turn", false, false, "已停止本轮回答生成"),
    AI_BUDGET_EXCEEDED("AI_BUDGET_EXCEEDED", 429, "ai", true, true, "平台 AI 服务额度暂已达上限，请稍后再试"),
    AI_CONCURRENCY_LIMITED("AI_CONCURRENCY_LIMITED", 429, "ai", true, false, "当前 AI 请求较多，请稍后重试"),
    AI_UPSTREAM_TIMEOUT("AI_UPSTREAM_TIMEOUT", 504, "ai", true, true, "AI 响应超时，请点击重试"),
    AI_UPSTREAM_UNAVAILABLE("AI_UPSTREAM_UNAVAILABLE", 503, "ai", true, true, "AI 服务暂时不可用，请稍后重试"),
    AI_UPSTREAM_ERROR("AI_UPSTREAM_ERROR", 502, "ai", true, true, "AI 服务开小差了，请点击重试"),
    AI_MID_STREAM_FAILED("AI_MID_STREAM_FAILED", 502, "ai", true, true, "回复生成中途中断，请点击重试本轮"),
    RAG_DEGRADED("RAG_DEGRADED", 200, "rag", false, true, "知识库检索已自动降级为关键词模式"),
    INTERNAL_ERROR("INTERNAL_ERROR", 500, "system", true, true, "系统繁忙，请稍后重试");

    private static final Map<String, KnowsErrorCode> BY_CODE;

    static {
        Map<String, KnowsErrorCode> map = new LinkedHashMap<>();
        for (KnowsErrorCode item : values()) {
            map.put(item.code, item);
        }
        BY_CODE = Collections.unmodifiableMap(map);
    }

    private final String code;
    private final int httpStatus;
    private final String category;
    private final boolean retryable;
    private final boolean alert;
    private final String userMessage;

    KnowsErrorCode(String code, int httpStatus, String category,
                   boolean retryable, boolean alert, String userMessage) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.category = category;
        this.retryable = retryable;
        this.alert = alert;
        this.userMessage = userMessage;
    }

    public String code() {
        return code;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String category() {
        return category;
    }

    public boolean retryable() {
        return retryable;
    }

    public boolean alert() {
        return alert;
    }

    public String userMessage() {
        return userMessage;
    }

    public static KnowsErrorCode fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return INTERNAL_ERROR;
        }
        return BY_CODE.getOrDefault(raw.trim(), INTERNAL_ERROR);
    }

    public static boolean isRegistered(String raw) {
        return raw != null && BY_CODE.containsKey(raw.trim());
    }
}
