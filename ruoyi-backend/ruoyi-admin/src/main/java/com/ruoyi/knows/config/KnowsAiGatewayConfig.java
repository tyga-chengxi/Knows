package com.ruoyi.knows.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * M2 统一 AI Gateway 与平台成本预算配置（绑定 knows.ai.*）。
 *
 * <p>默认仅启用 DashScope 主供应商，备用供应商与平台预算默认关闭，
 * 保证本地开发与既有测试零外部依赖启动。</p>
 */
@Configuration
@ConfigurationProperties(prefix = "knows.ai")
@Data
public class KnowsAiGatewayConfig {

    private Gateway gateway = new Gateway();
    private Budget budget = new Budget();

    @Data
    public static class Gateway {
        private boolean fallbackEnabled = false;
        private String fallbackProvider = "openai-compat";
        private String fallbackBaseUrl = "";
        private String fallbackApiKey = "";
        private String fallbackModel = "";
        private int connectTimeoutMs = 5000;
        private int readTimeoutMs = 60000;
        private int chatConcurrency = 16;
        private int embedConcurrency = 8;
        private int rerankConcurrency = 8;
        private float circuitFailureRate = 50f;
        private int circuitOpenSeconds = 30;
        private int circuitSlidingWindow = 20;
        private int circuitMinimumCalls = 5;
        private int circuitHalfOpenCalls = 3;
    }

    @Data
    public static class Budget {
        private boolean enabled = false;
        /** warn-only（仅告警）| enforce（100% 触线硬阻断） */
        private String mode = "enforce";
        /** 平台日成本预算上限（micros，1 元 = 1,000,000） */
        private long dailyMicros = 50_000_000L;
        /** 平台月成本预算上限（micros） */
        private long monthlyMicros = 1_000_000_000L;
        /** 单用户 AI 并发槽上限 */
        private int maxUserConcurrency = 2;

        public boolean isEnforceMode() {
            return !"warn-only".equalsIgnoreCase(mode == null ? "" : mode.trim());
        }
    }
}
