package com.ruoyi.knows.auth;

import com.ruoyi.knows.contract.KnowsBizException;
import com.ruoyi.knows.contract.KnowsErrorCode;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/**
 * M3 微信外部身份本地开发与测试安全桩（严禁在 prod profile 下启用）。
 */
@Component
public class DevStubWeChatAuth implements WeChatAuthPort {

    private static final String STUB_APP_ID = "wx_stub_app";
    private final Environment environment;

    public DevStubWeChatAuth(Environment environment) {
        this.environment = environment;
    }

    @Override
    public WeChatSession code2Session(String code) {
        assertNotProd();
        if (code == null || code.isBlank()) {
            throw new KnowsBizException(KnowsErrorCode.VALIDATION_FAILED, "微信登录 code 不能为空");
        }
        String digest = shortHash(code.trim());
        return new WeChatSession(STUB_APP_ID, "openid_" + digest, "unionid_" + digest);
    }

    @Override
    public String exchangePhoneNumber(String phoneCode) {
        assertNotProd();
        if (phoneCode == null || phoneCode.isBlank()) {
            throw new KnowsBizException(KnowsErrorCode.VALIDATION_FAILED, "微信手机号凭证 code 不能为空");
        }
        String trimmed = phoneCode.trim();
        if (trimmed.matches("^1[3-9]\\d{9}$")) {
            return trimmed;
        }
        // 根据 code 稳定派生测试用虚拟号段
        long num = Math.abs(trimmed.hashCode()) % 100_000_000L;
        return String.format("139%08d", num);
    }

    private void assertNotProd() {
        if (environment != null && Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> "prod".equalsIgnoreCase(p) || "production".equalsIgnoreCase(p))) {
            throw new IllegalStateException("生产环境禁止使用 DevStubWeChatAuth");
        }
    }

    private static String shortHash(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
