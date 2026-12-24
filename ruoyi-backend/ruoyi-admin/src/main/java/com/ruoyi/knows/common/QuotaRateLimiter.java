package com.ruoyi.knows.common;

import cn.hutool.cache.Cache;
import cn.hutool.cache.CacheUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.domain.KnowsApiQuota;
import com.ruoyi.knows.mapper.KnowsApiQuotaMapper;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/**
 * API 配额限流器（Redisson + knows_api_quota）
 * ASR 与 AI 两个入口共用，角色维度每日配额检查。
 *
 * 规则（架构定稿）：
 *   1. 读 knows_api_quota(roleId, apiType).daily_limit（配额配置绑定系统角色 sys_role）
 *   2. daily_limit == 0 → 放行（管理员豁免，0=不限）
 *   3. key = "quota:" + apiType + ":" + yyyyMMdd + ":" + roleId + ":" + userId
 *      （配额配置按角色、扣费计数按用户：roleId 决定额度，userId 决定扣谁的额度，
 *        防止同角色下不同用户互相挤占共享额度；userId 为空时回退仅 roleId 维度）
 *   4. count = RAtomicLong(key).incrementAndGet()
 *   5. 首次创建时 set expire 到次日零点
 *   6. count > daily_limit → 抛 ServiceException（403 文案）
 *
 * 配额绑定系统角色 sys_role（roleId = 登录用户主角色），与面试角色 knows_role 隔离。
 *
 * @author ruoyi
 */
@Component
public class QuotaRateLimiter {

    /** API类型：0=ASR语音识别 */
    public static final String API_TYPE_ASR = "0";
    /** API类型：1=AI大模型对话 */
    public static final String API_TYPE_AI = "1";
    /** API类型：2=简历智能分析（单次耗时远高于对话，独立配额便于管理端单独设限；无配额行=不限） */
    public static final String API_TYPE_RESUME = "2";

    /** 配额键前缀 */
    private static final String QUOTA_KEY_PREFIX = "quota:";

    /** 超限提示文案（ASR） */
    private static final String MSG_ASR_OVER = "今日语音识别次数已达上限，请改用文字答题";
    /** 超限提示文案（AI） */
    private static final String MSG_AI_OVER = "今日使用次数已达上限，请改用文字答题";
    /** 超限提示文案（简历分析） */
    private static final String MSG_RESUME_OVER = "今日简历分析次数已达上限，请明日再试";

    /** 配额配置缓存（key=roleId:apiType → dailyLimit，缺配/空=0）。TTL 60s；仅缓存配置，绝不缓存计数状态（计数走 Redis 原子自增） */
    private static final Cache<String, Integer> QUOTA_CACHE = CacheUtil.newTimedCache(60_000L);

    private final RedissonClient redissonClient;
    private final KnowsApiQuotaMapper quotaMapper;

    public QuotaRateLimiter(RedissonClient redissonClient, KnowsApiQuotaMapper quotaMapper) {
        this.redissonClient = redissonClient;
        this.quotaMapper = quotaMapper;
    }

    /**
     * 角色配额每日检查（配额配置按角色、扣费计数按用户），通过返回 void，超限抛 ServiceException。
     *
     * @param roleId  系统角色ID（登录用户主角色，决定配额额度）
     * @param userId  登录用户ID（决定计数维度；null 时回退仅 roleId，兼容旧行为）
     * @param apiType API类型（API_TYPE_ASR / API_TYPE_AI）
     */
    public void check(Long roleId, Long userId, String apiType) {
        // 1. 读配额配置（本地缓存 60s；查不到视为 0=不限）。语义不变：只缓存额度配置，计数仍每次走 Redis 原子自增
        String cfgKey = roleId + ":" + apiType;
        int dailyLimit = QUOTA_CACHE.get(cfgKey, () -> {
            KnowsApiQuota quota = quotaMapper.selectOne(new LambdaQueryWrapper<KnowsApiQuota>()
                    .eq(KnowsApiQuota::getRoleId, roleId)
                    .eq(KnowsApiQuota::getApiType, apiType));
            return (quota == null || quota.getDailyLimit() == null) ? 0 : quota.getDailyLimit();
        });

        // 2. daily_limit == 0 → 放行
        if (dailyLimit <= 0) {
            return;
        }

        // 3. 计数键：roleId 定额度，userId 定扣费主体；userId 为空回退 roleId 维度（防共享挤兑）
        String day = LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"));
        String key = QUOTA_KEY_PREFIX + apiType + ":" + day + ":" + roleId
                + (userId != null ? ":" + userId : "");

        // 4. 原子自增
        RAtomicLong counter = redissonClient.getAtomicLong(key);
        long count = counter.incrementAndGet();

        // 5. 首次创建（计数==1）时设置过期到次日零点，避免键永久残留
        if (count == 1L) {
            counter.expire(Duration.ofSeconds(nextDayTtl()));
        }

        // 6. 超限拦截（code=403，全局异常处理器原样回传，前端降级文字）
        if (count > dailyLimit) {
            throw new ServiceException(resolveOverMsg(apiType),
                    org.springframework.http.HttpStatus.FORBIDDEN.value());
        }
    }

    /** 按 API 类型给出超限文案 */
    private String resolveOverMsg(String apiType) {
        if (API_TYPE_ASR.equals(apiType)) {
            return MSG_ASR_OVER;
        }
        if (API_TYPE_RESUME.equals(apiType)) {
            return MSG_RESUME_OVER;
        }
        return MSG_AI_OVER;
    }

    /** 距次日零点的剩余秒数 */
    private long nextDayTtl() {
        LocalDate today = LocalDate.now();
        java.time.ZonedDateTime nextMidnight = today.atStartOfDay(ZoneId.systemDefault()).plusDays(1);
        return ChronoUnit.SECONDS.between(java.time.ZonedDateTime.now(), nextMidnight);
    }
}
