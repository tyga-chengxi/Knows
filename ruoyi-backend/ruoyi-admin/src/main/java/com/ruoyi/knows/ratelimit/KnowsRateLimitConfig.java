package com.ruoyi.knows.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * M5 应用层分布式限流配置（前缀 {@code knows.rate-limit}，支持按规则热覆盖窗口与阈值）。
 */
@Configuration
@ConfigurationProperties(prefix = "knows.rate-limit")
public class KnowsRateLimitConfig {

    private boolean enabled = true;
    private String keyPrefix = "knows:rl";
    private RateLimitFailureMode defaultFailureMode = RateLimitFailureMode.FAIL_OPEN;
    private Map<String, RuleSpec> rules = new LinkedHashMap<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = keyPrefix;
    }

    public RateLimitFailureMode getDefaultFailureMode() {
        return defaultFailureMode;
    }

    public void setDefaultFailureMode(RateLimitFailureMode defaultFailureMode) {
        this.defaultFailureMode = defaultFailureMode;
    }

    public Map<String, RuleSpec> getRules() {
        return rules;
    }

    public void setRules(Map<String, RuleSpec> rules) {
        this.rules = rules == null ? new LinkedHashMap<>() : rules;
    }

    public RuleSpec findRule(String ruleName) {
        return ruleName == null ? null : rules.get(ruleName);
    }

    public static class RuleSpec {
        private Boolean enabled;
        private Integer windowSeconds;
        private Integer maxRequests;
        private RateLimitFailureMode failureMode;

        public Boolean getEnabled() {
            return enabled;
        }

        public void setEnabled(Boolean enabled) {
            this.enabled = enabled;
        }

        public Integer getWindowSeconds() {
            return windowSeconds;
        }

        public void setWindowSeconds(Integer windowSeconds) {
            this.windowSeconds = windowSeconds;
        }

        public Integer getMaxRequests() {
            return maxRequests;
        }

        public void setMaxRequests(Integer maxRequests) {
            this.maxRequests = maxRequests;
        }

        public RateLimitFailureMode getFailureMode() {
            return failureMode;
        }

        public void setFailureMode(RateLimitFailureMode failureMode) {
            this.failureMode = failureMode;
        }
    }
}
