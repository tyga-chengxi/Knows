package com.ruoyi.knows.support.quota;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.common.QuotaRateLimiter;
import com.ruoyi.knows.common.QuotaReservation;
import com.ruoyi.knows.mapper.KnowsApiQuotaMapper;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.Codec;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * L2 独立隔离库：配额预占（日/月双限、0 维度不限、触顶封顶、release 归还与幂等、check 兼容、503）。
 */
class QuotaReservationIT extends AbstractIsolatedDbIT {

    @Autowired
    private QuotaRateLimiter quotaRateLimiter;
    @Autowired
    private RedissonClient redissonClient;
    @Autowired
    private KnowsApiQuotaMapper quotaMapper;

    @Test
    void dailyLimitHitUsesOriginalMessageAndSkipsMonthWhenMonthZero() {
        long roleId = 99101L;
        long userId = 94001L;
        insertQuota(roleId, QuotaRateLimiter.API_TYPE_AI, 1, 0);
        try {
            QuotaReservation first = quotaRateLimiter.reserve(
                    roleId, userId, QuotaRateLimiter.API_TYPE_AI);
            assertThat(first.isCounted()).isTrue();
            String dayKey = dayKey(QuotaRateLimiter.API_TYPE_AI, roleId, userId);
            String monthKey = monthKey(QuotaRateLimiter.API_TYPE_AI, roleId, userId);
            assertThat(redissonClient.getAtomicLong(dayKey).get()).isEqualTo(1L);
            assertThat(redissonClient.getKeys().countExists(monthKey)).isZero();

            assertThatThrownBy(() -> quotaRateLimiter.reserve(roleId, userId, QuotaRateLimiter.API_TYPE_AI))
                    .isInstanceOf(ServiceException.class)
                    .hasMessage("今日使用次数已达上限，请改用文字答题")
                    .satisfies(ex -> assertThat(((ServiceException) ex).getCode()).isEqualTo(403));
            assertThat(redissonClient.getAtomicLong(dayKey).get()).isEqualTo(2L);
            assertThat(redissonClient.getKeys().countExists(monthKey)).isZero();

            // 再次超限：已到 limit+1 封顶不再增长
            assertThatThrownBy(() -> quotaRateLimiter.reserve(roleId, userId, QuotaRateLimiter.API_TYPE_AI))
                    .isInstanceOf(ServiceException.class);
            assertThat(redissonClient.getAtomicLong(dayKey).get()).isEqualTo(2L);
            long ttl = redissonClient.getAtomicLong(dayKey).remainTimeToLive();
            assertThat(ttl).isGreaterThan(0L).isLessThanOrEqualTo(86_400_000L + 1000L);
            first.release();
        } finally {
            jdbc().update("DELETE FROM knows_api_quota WHERE role_id = ?", roleId);
        }
    }

    @Test
    void monthlyLimitHitReturnsMonthly403CapsCounterAndReleaseRestoresQuota() {
        long roleId = 99102L;
        long userId = 94002L;
        insertQuota(roleId, QuotaRateLimiter.API_TYPE_AI, 0, 2);
        try {
            QuotaReservation r1 = quotaRateLimiter.reserve(roleId, userId, QuotaRateLimiter.API_TYPE_AI);
            QuotaReservation r2 = quotaRateLimiter.reserve(roleId, userId, QuotaRateLimiter.API_TYPE_AI);
            assertThat(r1.isCounted()).isTrue();
            String dayKey = dayKey(QuotaRateLimiter.API_TYPE_AI, roleId, userId);
            String monthKey = monthKey(QuotaRateLimiter.API_TYPE_AI, roleId, userId);
            assertThat(redissonClient.getKeys().countExists(dayKey)).isZero();
            assertThat(redissonClient.getAtomicLong(monthKey).get()).isEqualTo(2L);
            long monthTtl = redissonClient.getAtomicLong(monthKey).remainTimeToLive();
            assertThat(monthTtl).isGreaterThan(0L)
                    .isLessThanOrEqualTo(Duration.ofDays(32).toMillis());

            assertThatThrownBy(() -> quotaRateLimiter.reserve(roleId, userId, QuotaRateLimiter.API_TYPE_AI))
                    .isInstanceOf(ServiceException.class)
                    .hasMessage("本月使用次数已达上限，请下月再试")
                    .satisfies(ex -> assertThat(((ServiceException) ex).getCode()).isEqualTo(403));
            assertThat(redissonClient.getAtomicLong(monthKey).get()).isEqualTo(3L);

            assertThatThrownBy(() -> quotaRateLimiter.reserve(roleId, userId, QuotaRateLimiter.API_TYPE_AI))
                    .isInstanceOf(ServiceException.class)
                    .hasMessage("本月使用次数已达上限，请下月再试");
            assertThat(redissonClient.getAtomicLong(monthKey).get()).isEqualTo(3L);

            // release 幂等：重复调用只归还一次
            r1.release();
            assertThat(r1.isReleased()).isTrue();
            assertThat(redissonClient.getAtomicLong(monthKey).get()).isEqualTo(2L);
            r1.release();
            assertThat(redissonClient.getAtomicLong(monthKey).get()).isEqualTo(2L);
            r2.release();
            assertThat(redissonClient.getAtomicLong(monthKey).get()).isEqualTo(1L);

            // 归还后额度恢复，可再次预占
            QuotaReservation again = quotaRateLimiter.reserve(roleId, userId, QuotaRateLimiter.API_TYPE_AI);
            assertThat(again.isCounted()).isTrue();
            assertThat(redissonClient.getAtomicLong(monthKey).get()).isEqualTo(2L);
        } finally {
            jdbc().update("DELETE FROM knows_api_quota WHERE role_id = ?", roleId);
        }
    }

    @Test
    void zeroLimitsNullOrMissingRowReturnNoopWithoutKeys() {
        long roleId = 99103L;
        long userId = 94003L;
        insertQuota(roleId, QuotaRateLimiter.API_TYPE_AI, 0, 0);
        try {
            QuotaReservation noop = quotaRateLimiter.reserve(roleId, userId, QuotaRateLimiter.API_TYPE_AI);
            assertThat(noop.isCounted()).isFalse();
            assertThatCode(noop::release).doesNotThrowAnyException();
            assertThat(redissonClient.getKeys().countExists(
                    dayKey(QuotaRateLimiter.API_TYPE_AI, roleId, userId))).isZero();
            assertThat(redissonClient.getKeys().countExists(
                    monthKey(QuotaRateLimiter.API_TYPE_AI, roleId, userId))).isZero();

            assertThat(quotaRateLimiter.reserve(null, userId, QuotaRateLimiter.API_TYPE_AI).isCounted())
                    .isFalse();
            assertThat(quotaRateLimiter.reserve(99199L, userId, QuotaRateLimiter.API_TYPE_AI).isCounted())
                    .isFalse();
        } finally {
            jdbc().update("DELETE FROM knows_api_quota WHERE role_id = ?", roleId);
        }
    }

    @Test
    void checkDelegatesToReserveWithoutReleasing() {
        long roleId = 99104L;
        long userId = 94004L;
        insertQuota(roleId, QuotaRateLimiter.API_TYPE_ASR, 2, 0);
        try {
            assertThatCode(() -> {
                quotaRateLimiter.check(roleId, userId, QuotaRateLimiter.API_TYPE_ASR);
                quotaRateLimiter.check(roleId, userId, QuotaRateLimiter.API_TYPE_ASR);
            }).doesNotThrowAnyException();
            String dayKey = dayKey(QuotaRateLimiter.API_TYPE_ASR, roleId, userId);
            assertThat(redissonClient.getAtomicLong(dayKey).get()).isEqualTo(2L);
            assertThatThrownBy(() -> quotaRateLimiter.check(roleId, userId, QuotaRateLimiter.API_TYPE_ASR))
                    .isInstanceOf(ServiceException.class)
                    .hasMessage("今日语音识别次数已达上限，请改用文字答题")
                    .satisfies(ex -> assertThat(((ServiceException) ex).getCode()).isEqualTo(403));
            assertThat(redissonClient.getAtomicLong(dayKey).get()).isEqualTo(3L);
        } finally {
            jdbc().update("DELETE FROM knows_api_quota WHERE role_id = ?", roleId);
        }
    }

    @Test
    void redisFailureThrows503() {
        long roleId = 99105L;
        insertQuota(roleId, QuotaRateLimiter.API_TYPE_RESUME, 5, 50);
        try {
            RedissonClient broken = mock(RedissonClient.class);
            when(broken.getScript(any(Codec.class))).thenThrow(new RuntimeException("redis unavailable"));
            QuotaRateLimiter limiter = new QuotaRateLimiter(broken, quotaMapper);
            assertThatThrownBy(() -> limiter.reserve(roleId, 94005L, QuotaRateLimiter.API_TYPE_RESUME))
                    .isInstanceOf(ServiceException.class)
                    .hasMessage("配额服务暂不可用，请稍后重试")
                    .satisfies(ex -> assertThat(((ServiceException) ex).getCode()).isEqualTo(503));
        } finally {
            jdbc().update("DELETE FROM knows_api_quota WHERE role_id = ?", roleId);
        }
    }

    private void insertQuota(long roleId, String apiType, int dailyLimit, int monthlyLimit) {
        jdbc().update("INSERT INTO knows_api_quota(role_id, api_type, daily_limit, monthly_limit, "
                        + "create_by, create_time, update_by, update_time, del_flag) "
                        + "VALUES (?, ?, ?, ?, 'it', NOW(), 'it', NOW(), '0')",
                roleId, apiType, dailyLimit, monthlyLimit);
    }

    private String dayKey(String apiType, long roleId, long userId) {
        String day = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        return "quota:" + apiType + ":" + day + ":" + roleId + ":" + userId;
    }

    private String monthKey(String apiType, long roleId, long userId) {
        String month = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMM"));
        return "quota:" + apiType + ":" + month + ":" + roleId + ":" + userId;
    }
}
