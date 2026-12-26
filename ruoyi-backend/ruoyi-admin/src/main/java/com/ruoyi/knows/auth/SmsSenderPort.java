package com.ruoyi.knows.auth;

/**
 * M3 短信发送端口：本地/测试走 {@link DevStubSmsSender}，生产通过环境变量切真实短信通道。
 */
public interface SmsSenderPort {

    String providerName();

    void sendVerificationCode(String phone, String scene, String code, long ttlSeconds);
}
