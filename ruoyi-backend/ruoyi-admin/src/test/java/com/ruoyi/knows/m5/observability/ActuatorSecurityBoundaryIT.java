package com.ruoyi.knows.m5.observability;

import com.ruoyi.knows.observability.KnowsMetrics;
import com.ruoyi.knows.observability.KnowsObservabilityMetrics;
import com.ruoyi.knows.observability.KnowsQueueMetricsBinder;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M5 L2 隔离集成测试：验证 Micrometer 业务指标 Bean 装配、Gauge 注册与 Actuator 内网/公网安全边界。
 */
class ActuatorSecurityBoundaryIT extends AbstractIsolatedDbIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private KnowsMetrics knowsMetrics;

    @Autowired
    private KnowsQueueMetricsBinder queueMetricsBinder;

    @Test
    void observabilityBeansAndActuatorSecurityBoundary_shouldBlockPublicSource() throws Exception {
        assertInstanceOf(KnowsObservabilityMetrics.class, knowsMetrics);
        assertNotNull(queueMetricsBinder);

        knowsMetrics.recordSseEvent("connect");
        assertTrue(meterRegistry.get(KnowsMetrics.SSE_EVENTS_TOTAL).tag("action", "connect").counter().count() >= 1.0);
        assertNotNull(meterRegistry.find(KnowsMetrics.SSE_ACTIVE_CONNECTIONS).gauge());
        assertNotNull(meterRegistry.find(KnowsMetrics.QUEUE_OUTBOX_PENDING).tag("status", "NEW").gauge());

        // 公网来源地址尝试访问 /actuator/prometheus 与 /actuator/health 必须被 @Order(1) 链拦截
        mockMvc.perform(get("/actuator/prometheus")
                        .with(req -> {
                            req.setRemoteAddr("203.0.113.55");
                            return req;
                        }))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/actuator/health")
                        .header("X-Forwarded-For", "198.51.100.77"))
                .andExpect(status().isForbidden());
    }
}
