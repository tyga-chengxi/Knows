package com.ruoyi.knows.observability;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

import java.net.InetAddress;

/**
 * M5 Actuator 安全过滤链（@Order(1) 独立接管 /actuator/health/** 与 /actuator/prometheus，零侵入原生 SecurityConfig）。
 *
 * <p>默认仅放行来自独立管理端口（如 9090，不发布宿主机端口）或内网私有地址/本机回环的抓取请求；
 * 公网来源 IP 与非暴露端点一律 fail-closed 拒绝，配合 Nginx 边缘 404 形成多层隔离。</p>
 */
@Configuration
public class KnowsActuatorSecurityConfig {

    @Value("${management.server.port:0}")
    private int managementPort;

    @Value("${knows.observability.actuator-internal-only:true}")
    private boolean internalOnly;

    @Bean
    @Order(1)
    public SecurityFilterChain knowsActuatorSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
                .securityMatcher("/actuator/health", "/actuator/health/**", "/actuator/prometheus")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .anyRequest().access((authentication, context) ->
                                new AuthorizationDecision(isAllowed(context.getRequest(), managementPort, internalOnly)))
                )
                .build();
    }

    /** 校验当前请求是否满足内网/管理端口访问边界（纯函数，便于 L1 单元测试） */
    public static boolean isAllowed(HttpServletRequest request, int managementPort, boolean internalOnly) {
        if (request == null) {
            return false;
        }
        return isAllowed(
                request.getLocalPort(),
                request.getRemoteAddr(),
                request.getHeader("X-Forwarded-For"),
                managementPort,
                internalOnly
        );
    }

    public static boolean isAllowed(int localPort, String remoteAddr, String forwardedFor,
                                    int managementPort, boolean internalOnly) {
        if (!internalOnly) {
            return true;
        }
        // 管理端口不对外发布也不经 Nginx 代理：同端口且无公网代理链时直接放行
        if (managementPort > 0 && localPort == managementPort) {
            return isNullOrInternalForwarded(forwardedFor);
        }
        // 非独立管理端口（如本地开发单端口）：必须本机/内网直连且不能携带公网 X-Forwarded-For
        return isInternalAddress(remoteAddr) && isNullOrInternalForwarded(forwardedFor);
    }

    private static boolean isNullOrInternalForwarded(String forwardedFor) {
        if (forwardedFor == null || forwardedFor.isBlank()) {
            return true;
        }
        String firstHop = forwardedFor.split(",")[0].trim();
        return isInternalAddress(firstHop);
    }

    public static boolean isInternalAddress(String ip) {
        if (ip == null || ip.isBlank()) {
            return false;
        }
        String trimmed = ip.trim();
        if ("localhost".equalsIgnoreCase(trimmed)
                || "127.0.0.1".equals(trimmed)
                || "::1".equals(trimmed)
                || "0:0:0:0:0:0:0:1".equals(trimmed)) {
            return true;
        }
        try {
            InetAddress addr = InetAddress.getByName(trimmed);
            if (addr.isLoopbackAddress() || addr.isSiteLocalAddress() || addr.isLinkLocalAddress()) {
                return true;
            }
            byte[] bytes = addr.getAddress();
            if (bytes.length == 4) {
                int b0 = bytes[0] & 0xFF;
                int b1 = bytes[1] & 0xFF;
                // 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16, 100.64.0.0/10 (CGNAT/容器内网)
                return b0 == 10
                        || (b0 == 172 && b1 >= 16 && b1 <= 31)
                        || (b0 == 192 && b1 == 168)
                        || (b0 == 100 && b1 >= 64 && b1 <= 127);
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
