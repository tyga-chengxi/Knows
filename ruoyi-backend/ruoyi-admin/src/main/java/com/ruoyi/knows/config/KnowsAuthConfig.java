package com.ruoyi.knows.config;

import lombok.Data;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import jakarta.servlet.Filter;

/**
 * M3 多端统一账号与服务端会话撤销配置（绑定 {@code knows.auth.*}）。
 *
 * <p>默认保留旧版 RuoYi JWT 兼容过渡窗口，短信与微信登录默认走安全本地 stub 端口，
 * 保障本地开发与隔离测试零外部凭据启动。</p>
 */
@Configuration
@ConfigurationProperties(prefix = "knows.auth")
@Data
public class KnowsAuthConfig {

    private boolean legacyTokenEnabled = true;
    private long accessTtlSeconds = 900L;
    private long refreshTtlSeconds = 604800L;
    private long refreshAbsoluteTtlSeconds = 2592000L;
    private int maxSessionsPerUser = 5;
    private boolean cookieSecure = false;
    private String cookieSameSite = "Lax";
    private String cookiePath = "/";
    private String webRefreshCookieName = "KNOWS_C_REFRESH";
    private String adminRefreshCookieName = "KNOWS_ADMIN_REFRESH";
    private Sms sms = new Sms();
    private WeChat wechat = new WeChat();

    /** 禁止 Spring Boot 自动将 KnowsAuthSessionFilter 重复注册到全局 Servlet 过滤链（仅由 SecurityConfig 挂载） */
    @Bean
    public FilterRegistrationBean<Filter> knowsAuthSessionFilterRegistration(
            @Qualifier("knowsAuthSessionFilter") Filter filter) {
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Data
    public static class Sms {
        private String provider = "stub";
        private long codeTtlSeconds = 300L;
        private long sendCooldownSeconds = 60L;
        private int maxDailyPerPhone = 10;
        private int maxDailyPerIp = 30;
        private String signName = "";
        private String templateCode = "";
        private String accessKeyId = "";
        private String accessKeySecret = "";
    }

    @Data
    public static class WeChat {
        private String provider = "stub";
        private String appId = "";
        private String appSecret = "";
    }
}
