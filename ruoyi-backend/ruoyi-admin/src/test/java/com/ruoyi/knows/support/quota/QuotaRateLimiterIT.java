package com.ruoyi.knows.support.quota;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.common.QuotaRateLimiter;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import org.junit.jupiter.api.Test;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L2 独立隔离库：配额计数按用户隔离、超限 403、Redis 计数键 TTL、0=不限不计数。
 */
class QuotaRateLimiterIT extends AbstractIsolatedDbIT {

    @Autowired
    private QuotaRateLimiter quotaRateLimiter;
    @Autowired
    private RedissonClient redissonClient;

    @Test
    void quotaCountsPerUserAndSetsTtl() {
        long roleId = 999L;
        long userId = 91001L;
        insertQuota(roleId, QuotaRateLimiter.API_TYPE_ASR, 2);
        try {
            quotaRateLimiter.check(roleId, userId, QuotaRateLimiter.API_TYPE_ASR);
            quotaRateLimiter.check(roleId, userId, QuotaRateLimiter.API_TYPE_ASR);

            String key = quotaKey(QuotaRateLimiter.API_TYPE_ASR, roleId, userId);
            RAtomicLong counter = redissonClient.getAtomicLong(key);
            assertThat(counter.get()).isEqualTo(2L);
            long ttl = counter.remainTimeToLive();
            assertThat(ttl).isGreaterThan(0L);
            assertThat(ttl).isLessThanOrEqualTo(86_400_000L + 1000L);

            // 第三次超限：先自增再拦截，返回 code=403
            assertThatThrownBy(() -> quotaRateLimiter.check(roleId, userId, QuotaRateLimiter.API_TYPE_ASR))
                    .isInstanceOf(ServiceException.class)
                    .satisfies(ex -> assertThat(((ServiceException) ex).getCode()).isEqualTo(403));
            assertThat(counter.get()).isEqualTo(3L);

            // 同角色另一用户独立计数：
            long otherUser = 91002L;
            quotaRateLimiter.check(roleId, otherUser, QuotaRateLimiter.API_TYPE_ASR);
            assertThat(redissonClient.getAtomicLong(
                    quotaKey(QuotaRateLimiter.API_TYPE_ASR, roleId, otherUser)).get()).isEqualTo(1L);
        } finally {
            jdbc().update("DELETE FROM knows_api_quota WHERE role_id = ?", roleId);
        }
    }

    @Test
    void zeroDailyLimitIsUnlimitedAndDoesNotCount() {
        long roleId = 998L;
        long userId = 92001L;
        insertQuota(roleId, QuotaRateLimiter.API_TYPE_AI, 0);
        try {
            assertThatCode(() -> {
                quotaRateLimiter.check(roleId, userId, QuotaRateLimiter.API_TYPE_AI);
                quotaRateLimiter.check(roleId, userId, QuotaRateLimiter.API_TYPE_AI);
                quotaRateLimiter.check(roleId, userId, QuotaRateLimiter.API_TYPE_AI);
            }).doesNotThrowAnyException();
            String key = quotaKey(QuotaRateLimiter.API_TYPE_AI, roleId, userId);
            assertThat(redissonClient.getKeys().countExists(key)).isZero();
        } finally {
            jdbc().update("DELETE FROM knows_api_quota WHERE role_id = ?", roleId);
        }
    }

    @Test
    void seededSeekerQuotaAllowsFirstCallAndRecordsCounter() {
        long roleId = 5L;
        long userId = 93001L;
        assertThatCode(() -> quotaRateLimiter.check(roleId, userId, QuotaRateLimiter.API_TYPE_AI))
                .doesNotThrowAnyException();
        assertThat(redissonClient.getAtomicLong(
                quotaKey(QuotaRateLimiter.API_TYPE_AI, roleId, userId)).get()).isEqualTo(1L);
    }

    private void insertQuota(long roleId, String apiType, int dailyLimit) {
        jdbc().update("INSERT INTO knows_api_quota(role_id, api_type, daily_limit, monthly_limit, "
                        + "create_by, create_time, update_by, update_time, del_flag) "
                        + "VALUES (?, ?, ?, ?, 'it', NOW(), 'it', NOW(), '0')",
                roleId, apiType, dailyLimit, Math.max(dailyLimit, 0) * 30);
    }

    private String quotaKey(String apiType, long roleId, long userId) {
        String day = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        return "quota:" + apiType + ":" + day + ":" + roleId + ":" + userId;
    }
}
