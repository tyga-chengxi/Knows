package com.ruoyi.knows.ratelimit;

/**
 * M5 应用层 Redis Lua 分布式限流的维度策略。
 */
public enum RateLimitDimension {
    /** 仅按客户端 IP 限流 */
    IP,
    /** 仅按已登录用户 ID 限流（未登录时回落 IP） */
    USER,
    /** 全局共享单桶限流（如离线 RAG 评测等重资源管理接口） */
    GLOBAL,
    /** 同时按 IP 与用户双桶限流（任一超限即拒绝） */
    IP_AND_USER,
    /** 按目标账号/手机号（由 keyParam 提取）+ IP 双桶防爆破 */
    ACCOUNT_OR_IP
}
