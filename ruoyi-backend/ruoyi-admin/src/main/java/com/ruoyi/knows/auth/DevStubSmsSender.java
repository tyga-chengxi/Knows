package com.ruoyi.knows.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * M3 短信验证码本地开发与测试安全桩（严禁在 prod profile 下启用）。
 *
 * <p>不触发真实外部短信费用；验证码仅缓存在本机内存供自动化测试与开发调试提取，不打印明文手机号。</p>
 */
@Component
public class DevStubSmsSender implements SmsSenderPort {

    private static final Logger log = LoggerFactory.getLogger(DevStubSmsSender.class);
    private final Environment environment;
    private final ConcurrentHashMap<String, String> lastCodes = new ConcurrentHashMap<>();

    public DevStubSmsSender(Environment environment) {
        this.environment = environment;
    }

    @Override
    public String providerName() {
        return "stub";
    }

    @Override
    public void sendVerificationCode(String phone, String scene, String code, long ttlSeconds) {
        if (isProdProfile()) {
            throw new IllegalStateException("生产环境禁止使用 DevStubSmsSender，请配置真实短信供应商");
        }
        String key = cacheKey(phone, scene);
        lastCodes.put(key, code);
        log.info("[SMS-STUB] 已模拟发送验证码 phone={} scene={} ttl={}s",
                KnowsJwtService.maskPhone(phone), scene, ttlSeconds);
    }

    /** 仅供开发/隔离测试读取最近一次模拟发送的验证码 */
    public String getLastCode(String phone, String scene) {
        if (isProdProfile()) {
            return null;
        }
        return lastCodes.get(cacheKey(phone, scene));
    }

    public void clearTestCodes() {
        lastCodes.clear();
    }

    private boolean isProdProfile() {
        if (environment == null) {
            return false;
        }
        return Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> "prod".equalsIgnoreCase(p) || "production".equalsIgnoreCase(p));
    }

    private static String cacheKey(String phone, String scene) {
        return (phone == null ? "" : phone.trim()) + ":" + (scene == null ? "login" : scene.trim().toLowerCase());
    }
}
