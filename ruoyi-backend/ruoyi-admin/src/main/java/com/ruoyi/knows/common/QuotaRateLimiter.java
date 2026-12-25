package com.ruoyi.knows.common;

import cn.hutool.cache.Cache;
import cn.hutool.cache.CacheUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.domain.KnowsApiQuota;
import com.ruoyi.knows.mapper.KnowsApiQuotaMapper;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * API 配额限流器（Redisson Lua + knows_api_quota）
 * ASR / AI / 简历分析共用，角色维度日/月双限流。
 *
 * 规则：
 *   1. 读 knows_api_quota(roleId, apiType) 的 daily_limit / monthly_limit；缺行=不限，某维 0=该维不限；
 *   2. roleId=null 或两维均不限 → 不计数，返回 noop 预占凭证；
 *   3. Redis Lua 原子校验两维计数：已触顶维度仅从 limit 自增到 limit+1 后封顶不再增长，
 *      不增加未触顶维度；日限优先判定；
 *   4. 未超限时对启用维度自增，首次或缺失 TTL 时补齐到次日零点/次月零点；
 *   5. 日键 quota:{apiType}:{yyyyMMdd}:{roleId}:{userId}，月键 quota:{apiType}:{yyyyMM}:{roleId}:{userId}；
 *   6. 超限抛 ServiceException(403)（日限文案保持原文，月限使用本新月度文案）；Redis 异常抛 503。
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

    private static final String MSG_ASR_OVER_DAY = "今日语音识别次数已达上限，请改用文字答题";
    private static final String MSG_AI_OVER_DAY = "今日使用次数已达上限，请改用文字答题";
    private static final String MSG_RESUME_OVER_DAY = "今日简历分析次数已达上限，请明日再试";
    private static final String MSG_ASR_OVER_MONTH = "本月语音识别次数已达上限，请下月再试";
    private static final String MSG_AI_OVER_MONTH = "本月使用次数已达上限，请下月再试";
    private static final String MSG_RESUME_OVER_MONTH = "本月简历分析次数已达上限，请下月再试";

    /** 日月双限原子校验/自增脚本：返回 0=通过，1=日超，2=月超（日优先） */
    private static final String RESERVE_SCRIPT =
            "local dayLimit = tonumber(ARGV[1]) "
                    + "local monthLimit = tonumber(ARGV[2]) "
                    + "local dayTtl = tonumber(ARGV[3]) "
                    + "local monthTtl = tonumber(ARGV[4]) "
                    + "local dayCount = tonumber(redis.call('GET', KEYS[1]) or '0') "
                    + "local monthCount = tonumber(redis.call('GET', KEYS[2]) or '0') "
                    + "local dayOver = dayLimit > 0 and dayCount >= dayLimit "
                    + "local monthOver = monthLimit > 0 and monthCount >= monthLimit "
                    + "if dayOver or monthOver then "
                    + "  if dayOver and dayCount == dayLimit then "
                    + "    redis.call('INCR', KEYS[1]) "
                    + "    if redis.call('PTTL', KEYS[1]) < 0 then redis.call('PEXPIRE', KEYS[1], dayTtl) end "
                    + "  end "
                    + "  if monthOver and monthCount == monthLimit then "
                    + "    redis.call('INCR', KEYS[2]) "
                    + "    if redis.call('PTTL', KEYS[2]) < 0 then redis.call('PEXPIRE', KEYS[2], monthTtl) end "
                    + "  end "
                    + "  if dayOver then return 1 else return 2 end "
                    + "end "
                    + "if dayLimit > 0 then "
                    + "  local c = redis.call('INCR', KEYS[1]) "
                    + "  if c == 1 or redis.call('PTTL', KEYS[1]) < 0 then redis.call('PEXPIRE', KEYS[1], dayTtl) end "
                    + "end "
                    + "if monthLimit > 0 then "
                    + "  local c = redis.call('INCR', KEYS[2]) "
                    + "  if c == 1 or redis.call('PTTL', KEYS[2]) < 0 then redis.call('PEXPIRE', KEYS[2], monthTtl) end "
                    + "end "
                    + "return 0";

    /** 配额配置缓存（key=roleId:apiType → QuotaConfig）。TTL 60s；仅缓存配置，绝不缓存计数状态 */
    private static final Cache<String, QuotaConfig> QUOTA_CACHE = CacheUtil.newTimedCache(60_000L);

    private final RedissonClient redissonClient;
    private final KnowsApiQuotaMapper quotaMapper;

    public QuotaRateLimiter(RedissonClient redissonClient, KnowsApiQuotaMapper quotaMapper) {
        this.redissonClient = redissonClient;
        this.quotaMapper = quotaMapper;
    }

    /** 配额配置（0 表示该维不限） */
    public record QuotaConfig(int dailyLimit, int monthlyLimit) {
    }

    /**
     * 配额检查（兼容旧调用）：委托 reserve 且不释放预占。
     *
     * @param roleId  系统角色ID（登录用户主角色，决定配额额度）
     * @param userId  登录用户ID（决定计数维度；null 时回退仅 roleId，兼容旧行为）
     * @param apiType API类型（API_TYPE_ASR / API_TYPE_AI / API_TYPE_RESUME）
     */
    public void check(Long roleId, Long userId, String apiType) {
        reserve(roleId, userId, apiType);
    }

    /**
     * 预占配额：通过则返回凭证（本地失败/END 未发生外部调用时调用 release 归还），超限抛 403，Redis 异常抛 503。
     */
    public QuotaReservation reserve(Long roleId, Long userId, String apiType) {
        if (roleId == null) {
            return QuotaReservation.noop();
        }
        QuotaConfig config = QUOTA_CACHE.get(roleId + ":" + apiType, () -> {
            KnowsApiQuota quota = quotaMapper.selectOne(new LambdaQueryWrapper<KnowsApiQuota>()
                    .eq(KnowsApiQuota::getRoleId, roleId)
                    .eq(KnowsApiQuota::getApiType, apiType));
            int daily = quota == null || quota.getDailyLimit() == null ? 0 : quota.getDailyLimit();
            int monthly = quota == null || quota.getMonthlyLimit() == null ? 0 : quota.getMonthlyLimit();
            return new QuotaConfig(daily, monthly);
        });
        if (config.dailyLimit() <= 0 && config.monthlyLimit() <= 0) {
            return QuotaReservation.noop();
        }

        LocalDate today = LocalDate.now();
        String userSuffix = userId != null ? ":" + userId : "";
        String dayKey = QUOTA_KEY_PREFIX + apiType + ":" + today.format(DateTimeFormatter.ofPattern("yyyyMMdd"))
                + ":" + roleId + userSuffix;
        String monthKey = QUOTA_KEY_PREFIX + apiType + ":" + today.format(DateTimeFormatter.ofPattern("yyyyMM"))
                + ":" + roleId + userSuffix;

        ZonedDateTime now = ZonedDateTime.now(ZoneId.systemDefault());
        long dayTtlMs = Math.max(1000L, TimeUnit.SECONDS.toMillis(
                java.time.temporal.ChronoUnit.SECONDS.between(now,
                        today.atStartOfDay(ZoneId.systemDefault()).plusDays(1))));
        ZonedDateTime nextMonthStart = today.withDayOfMonth(1).plusMonths(1)
                .atStartOfDay(ZoneId.systemDefault());
        long monthTtlMs = Math.max(1000L, TimeUnit.SECONDS.toMillis(
                java.time.temporal.ChronoUnit.SECONDS.between(now, nextMonthStart)));

        Long result;
        try {
            List<Object> keys = new ArrayList<>(2);
            keys.add(dayKey);
            keys.add(monthKey);
            RScript script = redissonClient.getScript(StringCodec.INSTANCE);
            result = script.eval(RScript.Mode.READ_WRITE, RESERVE_SCRIPT, RScript.ReturnType.INTEGER,
                    keys, config.dailyLimit(), config.monthlyLimit(), dayTtlMs, monthTtlMs);
        } catch (Exception e) {
            throw new ServiceException("配额服务暂不可用，请稍后重试",
                    HttpStatus.SERVICE_UNAVAILABLE.value());
        }
        if (result != null && result == 1L) {
            throw new ServiceException(resolveDayOverMsg(apiType), HttpStatus.FORBIDDEN.value());
        }
        if (result != null && result == 2L) {
            throw new ServiceException(resolveMonthOverMsg(apiType), HttpStatus.FORBIDDEN.value());
        }
        return QuotaReservation.of(redissonClient, dayKey, config.dailyLimit() > 0,
                monthKey, config.monthlyLimit() > 0);
    }

    /** 按 API 类型给出日限超限文案 */
    private String resolveDayOverMsg(String apiType) {
        if (API_TYPE_ASR.equals(apiType)) {
            return MSG_ASR_OVER_DAY;
        }
        if (API_TYPE_RESUME.equals(apiType)) {
            return MSG_RESUME_OVER_DAY;
        }
        return MSG_AI_OVER_DAY;
    }

    /** 按 API 类型给出月限超限文案 */
    private String resolveMonthOverMsg(String apiType) {
        if (API_TYPE_ASR.equals(apiType)) {
            return MSG_ASR_OVER_MONTH;
        }
        if (API_TYPE_RESUME.equals(apiType)) {
            return MSG_RESUME_OVER_MONTH;
        }
        return MSG_AI_OVER_MONTH;
    }
}
