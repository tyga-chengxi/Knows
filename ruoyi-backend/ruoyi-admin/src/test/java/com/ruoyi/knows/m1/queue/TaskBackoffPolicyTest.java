package com.ruoyi.knows.m1.queue;

import com.ruoyi.knows.queue.TaskBackoffPolicy;
import com.ruoyi.knows.queue.TaskPermanentException;
import com.ruoyi.knows.queue.TaskRetryableException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Properties;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 零库单测：TaskBackoffPolicy（指数退避、上限封顶、固定种子抖动范围与可重试边界）。
 */
class TaskBackoffPolicyTest {

    @Test
    void exponentialSequenceCapsAtMaxDelayWhenJitterDisabled() {
        TaskBackoffPolicy policy = new TaskBackoffPolicy(30_000L, 120_000L, 0.0d, new Random(1L));

        assertThat(policy.nextDelay(0)).isEqualTo(Duration.ofSeconds(30));
        assertThat(policy.nextDelay(1)).isEqualTo(Duration.ofSeconds(30));
        assertThat(policy.nextDelay(2)).isEqualTo(Duration.ofSeconds(60));
        assertThat(policy.nextDelay(3)).isEqualTo(Duration.ofSeconds(120));
        assertThat(policy.nextDelay(4)).isEqualTo(Duration.ofSeconds(120));
        assertThat(policy.nextDelay(50)).isEqualTo(Duration.ofSeconds(120));
    }

    @Test
    void jitterStaysWithinConfiguredBoundsAndIsDeterministicWithSeed() {
        TaskBackoffPolicy p1 = new TaskBackoffPolicy(30_000L, 600_000L, 0.1d, new Random(20261226L));
        TaskBackoffPolicy p2 = new TaskBackoffPolicy(30_000L, 600_000L, 0.1d, new Random(20261226L));

        for (int i = 0; i < 20; i++) {
            long d1 = p1.nextDelayMillis(1);
            long d2 = p2.nextDelayMillis(1);
            assertThat(d1).isEqualTo(d2);
            assertThat(d1).isBetween(27_000L, 33_000L);
        }

        TaskBackoffPolicy capped = new TaskBackoffPolicy(30_000L, 60_000L, 0.2d, new Random(99L));
        for (int i = 0; i < 20; i++) {
            assertThat(capped.nextDelayMillis(5)).isBetween(48_000L, 60_000L);
        }
    }

    @Test
    void nextDelayWithPropertiesOverridesAndFallsBackOnInvalidValues() {
        TaskBackoffPolicy policy = new TaskBackoffPolicy(30_000L, 600_000L, 0.0d, new Random(7L));
        Properties props = new Properties();
        props.setProperty("knows.queue.retry.base-delay-ms", "1000");
        props.setProperty("knows.queue.retry.max-delay-ms", "3000");
        props.setProperty("knows.queue.retry.jitter-ratio", "0");

        assertThat(policy.nextDelay(1, props)).isEqualTo(Duration.ofMillis(1000));
        assertThat(policy.nextDelay(2, props)).isEqualTo(Duration.ofMillis(2000));
        assertThat(policy.nextDelay(3, props)).isEqualTo(Duration.ofMillis(3000));

        Properties bad = new Properties();
        bad.setProperty("baseDelayMs", "not-a-number");
        assertThat(policy.nextDelay(1, bad)).isEqualTo(Duration.ofMillis(30_000L));
    }

    @Test
    void shouldRetryRespectsAttemptBoundsAndPermanentExceptions() {
        TaskBackoffPolicy policy = new TaskBackoffPolicy();

        assertThat(policy.shouldRetry(0, 3)).isTrue();
        assertThat(policy.shouldRetry(1, 3)).isTrue();
        assertThat(policy.shouldRetry(2, 3)).isTrue();
        assertThat(policy.shouldRetry(3, 3)).isFalse();
        assertThat(policy.shouldRetry(4, 3)).isFalse();

        assertThat(policy.shouldRetry(new TaskPermanentException("bad payload"), 1, 5)).isFalse();
        assertThat(policy.shouldRetry(null, 1, 5)).isFalse();
        assertThat(policy.shouldRetry(new TaskRetryableException("timeout"), 1, 3)).isTrue();
        assertThat(policy.shouldRetry(new RuntimeException("transient"), 2, 3)).isTrue();
        assertThat(policy.shouldRetry(new TaskRetryableException("timeout"), 3, 3)).isFalse();
    }
}
