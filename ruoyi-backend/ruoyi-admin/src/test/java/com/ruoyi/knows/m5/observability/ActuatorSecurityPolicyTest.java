package com.ruoyi.knows.m5.observability;

import com.ruoyi.knows.observability.KnowsActuatorSecurityConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M5 L1 纯逻辑测试：Actuator 9090 内网安全策略（放行管理端口/私有地址，拒绝公网 IP 与公网代理链）。
 */
class ActuatorSecurityPolicyTest {

    @Test
    void managementPort_shouldAllowInternalScrapeAndRejectPublicForwardedFor() {
        assertTrue(KnowsActuatorSecurityConfig.isAllowed(9090, "172.18.0.5", null, 9090, true));
        assertTrue(KnowsActuatorSecurityConfig.isAllowed(9090, "172.18.0.5", "10.0.0.2", 9090, true));
        assertFalse(KnowsActuatorSecurityConfig.isAllowed(9090, "172.18.0.5", "203.0.113.10, 172.18.0.2", 9090, true));
    }

    @Test
    void standardPort_shouldOnlyAllowLoopbackAndPrivateNetworks() {
        assertTrue(KnowsActuatorSecurityConfig.isAllowed(8080, "127.0.0.1", null, 9090, true));
        assertTrue(KnowsActuatorSecurityConfig.isAllowed(8080, "::1", null, 9090, true));
        assertTrue(KnowsActuatorSecurityConfig.isAllowed(8080, "10.20.30.40", null, 9090, true));
        assertTrue(KnowsActuatorSecurityConfig.isAllowed(8080, "172.16.0.10", null, 9090, true));
        assertTrue(KnowsActuatorSecurityConfig.isAllowed(8080, "192.168.1.25", null, 9090, true));

        assertFalse(KnowsActuatorSecurityConfig.isAllowed(8080, "8.8.8.8", null, 9090, true));
        assertFalse(KnowsActuatorSecurityConfig.isAllowed(8080, "203.0.113.7", null, 9090, true));
        assertFalse(KnowsActuatorSecurityConfig.isAllowed(8080, "172.32.0.1", null, 9090, true));
        assertFalse(KnowsActuatorSecurityConfig.isAllowed(8080, "127.0.0.1", "198.51.100.9", 9090, true));
    }

    @Test
    void internalOnlyDisabled_shouldAllowExplicitOverride() {
        assertTrue(KnowsActuatorSecurityConfig.isAllowed(8080, "203.0.113.99", null, 9090, false));
        assertFalse(KnowsActuatorSecurityConfig.isAllowed(null, 9090, true));
    }
}
