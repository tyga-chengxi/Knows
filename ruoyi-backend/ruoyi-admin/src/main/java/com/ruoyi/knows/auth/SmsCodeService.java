package com.ruoyi.knows.auth;

import com.ruoyi.knows.config.KnowsAuthConfig;
import com.ruoyi.knows.contract.KnowsBizException;
import com.ruoyi.knows.contract.KnowsErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * M3 短信验证码服务：6 位随机码、5 分钟 TTL、单次消费即删、错试 5 次锁定、IP + 手机号双桶限流。
 *
 * <p>Redis 为空时退回进程内内存桶（便于零容器 L1 单测完整验证限流、过期与单次消费规则）。</p>
 */
@Service
public class SmsCodeService {

    private static final Logger log = LoggerFactory.getLogger(SmsCodeService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final Set<String> VALID_SCENES = Set.of("login", "bind", "rebind");
    public static final int MAX_VERIFY_ATTEMPTS = 5;

    private final KnowsAuthConfig authConfig;
    private final SmsSenderPort smsSender;
    private final StringRedisTemplate coreTemplate;
    private final JdbcTemplate jdbcTemplate;

    /** 仅无 Redis（L1 纯逻辑测试）使用的内存存储 */
    private final ConcurrentHashMap<String, MemoryEntry> memoryStore = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> memoryCooldowns = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicInteger> memoryDailyCounts = new ConcurrentHashMap<>();

    @Autowired
    public SmsCodeService(KnowsAuthConfig authConfig,
                          SmsSenderPort smsSender,
                          @Qualifier("knowsCoreStringRedisTemplate") StringRedisTemplate coreTemplate,
                          JdbcTemplate jdbcTemplate) {
        this.authConfig = authConfig;
        this.smsSender = smsSender;
        this.coreTemplate = coreTemplate;
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 供 L1 纯逻辑单测直接构造 */
    public SmsCodeService(KnowsAuthConfig authConfig, SmsSenderPort smsSender) {
        this(authConfig, smsSender, null, null);
    }

    /** 发送 6 位验证码（IP + 手机号双桶限流 + 冷却检查） */
    public SendResult sendCode(String rawPhone, String rawScene, String clientIp) {
        String phone = KnowsJwtService.normalizeAndValidatePhone(rawPhone);
        String scene = normalizeScene(rawScene);
        String ip = (clientIp == null || clientIp.isBlank()) ? "unknown" : clientIp.trim();
        KnowsAuthConfig.Sms cfg = authConfig == null ? new KnowsAuthConfig.Sms() : authConfig.getSms();

        long cooldownSec = Math.max(1L, cfg.getSendCooldownSeconds());
        long ttlSec = Math.max(30L, cfg.getCodeTtlSeconds());
        int maxPhoneDaily = Math.max(1, cfg.getMaxDailyPerPhone());
        int maxIpDaily = Math.max(1, cfg.getMaxDailyPerIp());

        if (!checkAndConsumeRateLimit(phone, ip, cooldownSec, maxPhoneDaily, maxIpDaily)) {
            writeAuditLog(phone, scene, ip, smsSender.providerName(), "RATE_LIMITED", "触发频率或日上限限制");
            throw new KnowsBizException(KnowsErrorCode.AUTH_SMS_RATE_LIMITED);
        }

        String code = generateSixDigitCode();
        storeCode(phone, scene, code, ttlSec);
        try {
            smsSender.sendVerificationCode(phone, scene, code, ttlSec);
            writeAuditLog(phone, scene, ip, smsSender.providerName(), "SENT", "");
            return new SendResult(KnowsJwtService.maskPhone(phone), scene, ttlSec, cooldownSec);
        } catch (RuntimeException e) {
            clearStoredCode(phone, scene);
            writeAuditLog(phone, scene, ip, smsSender.providerName(), "FAILED", safeMsg(e));
            throw e;
        }
    }

    /** 校验并单次消费验证码（过期/错误/超过错试上限均拒绝） */
    public void verifyAndConsume(String rawPhone, String rawScene, String rawCode) {
        String phone = KnowsJwtService.normalizeAndValidatePhone(rawPhone);
        String scene = normalizeScene(rawScene);
        String code = rawCode == null ? "" : rawCode.trim();
        if (!code.matches("^\\d{6}$")) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_SMS_CODE_INVALID);
        }

        if (coreTemplate != null) {
            verifyWithRedis(phone, scene, code);
        } else {
            verifyWithMemory(phone, scene, code);
        }
    }

    public static String generateSixDigitCode() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    public static String normalizeScene(String raw) {
        String s = raw == null || raw.isBlank() ? "login" : raw.trim().toLowerCase(Locale.ROOT);
        if (!VALID_SCENES.contains(s)) {
            throw new KnowsBizException(KnowsErrorCode.VALIDATION_FAILED, "不支持的验证码场景: " + raw);
        }
        return s;
    }

    private boolean checkAndConsumeRateLimit(String phone, String ip, long cooldownSec,
                                             int maxPhoneDaily, int maxIpDaily) {
        String today = LocalDate.now().format(DAY_FMT);
        String cdKey = "auth:sms:cd:" + phone;
        String phoneDayKey = "auth:sms:day:phone:" + today + ":" + phone;
        String ipDayKey = "auth:sms:day:ip:" + today + ":" + ip;

        if (coreTemplate != null) {
            Boolean cdAcquired = coreTemplate.opsForValue().setIfAbsent(cdKey, "1", Duration.ofSeconds(cooldownSec));
            if (!Boolean.TRUE.equals(cdAcquired)) {
                return false;
            }
            Long phoneCount = coreTemplate.opsForValue().increment(phoneDayKey);
            if (phoneCount != null && phoneCount == 1L) {
                coreTemplate.expire(phoneDayKey, Duration.ofDays(2));
            }
            Long ipCount = coreTemplate.opsForValue().increment(ipDayKey);
            if (ipCount != null && ipCount == 1L) {
                coreTemplate.expire(ipDayKey, Duration.ofDays(2));
            }
            return (phoneCount == null || phoneCount <= maxPhoneDaily)
                    && (ipCount == null || ipCount <= maxIpDaily);
        }

        long now = System.currentTimeMillis();
        Long until = memoryCooldowns.get(cdKey);
        if (until != null && until > now) {
            return false;
        }
        int pCount = memoryDailyCounts.computeIfAbsent(phoneDayKey, k -> new AtomicInteger(0)).incrementAndGet();
        int iCount = memoryDailyCounts.computeIfAbsent(ipDayKey, k -> new AtomicInteger(0)).incrementAndGet();
        if (pCount > maxPhoneDaily || iCount > maxIpDaily) {
            return false;
        }
        memoryCooldowns.put(cdKey, now + cooldownSec * 1000L);
        return true;
    }

    private void storeCode(String phone, String scene, String code, long ttlSec) {
        String codeKey = codeKey(phone, scene);
        String errKey = errKey(phone, scene);
        if (coreTemplate != null) {
            coreTemplate.opsForValue().set(codeKey, code, Duration.ofSeconds(ttlSec));
            coreTemplate.delete(errKey);
        } else {
            memoryStore.put(codeKey, new MemoryEntry(code, System.currentTimeMillis() + ttlSec * 1000L, 0));
        }
    }

    private void clearStoredCode(String phone, String scene) {
        if (coreTemplate != null) {
            coreTemplate.delete(codeKey(phone, scene));
            coreTemplate.delete(errKey(phone, scene));
        } else {
            memoryStore.remove(codeKey(phone, scene));
        }
    }

    private void verifyWithRedis(String phone, String scene, String code) {
        String codeKey = codeKey(phone, scene);
        String errKey = errKey(phone, scene);
        String expected = coreTemplate.opsForValue().get(codeKey);
        if (expected == null || expected.isBlank()) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_SMS_CODE_INVALID);
        }
        if (!expected.equals(code)) {
            Long fails = coreTemplate.opsForValue().increment(errKey);
            if (fails != null && fails == 1L) {
                coreTemplate.expire(errKey, Duration.ofMinutes(10));
            }
            if (fails != null && fails >= MAX_VERIFY_ATTEMPTS) {
                coreTemplate.delete(codeKey);
            }
            throw new KnowsBizException(KnowsErrorCode.AUTH_SMS_CODE_INVALID);
        }
        // 单次消费即删，严禁复用
        coreTemplate.delete(codeKey);
        coreTemplate.delete(errKey);
    }

    private void verifyWithMemory(String phone, String scene, String code) {
        String key = codeKey(phone, scene);
        MemoryEntry entry = memoryStore.get(key);
        if (entry == null || entry.expiresAtMs < System.currentTimeMillis()) {
            memoryStore.remove(key);
            throw new KnowsBizException(KnowsErrorCode.AUTH_SMS_CODE_INVALID);
        }
        if (!entry.code.equals(code)) {
            int nextAttempts = entry.failedAttempts + 1;
            if (nextAttempts >= MAX_VERIFY_ATTEMPTS) {
                memoryStore.remove(key);
            } else {
                memoryStore.put(key, new MemoryEntry(entry.code, entry.expiresAtMs, nextAttempts));
            }
            throw new KnowsBizException(KnowsErrorCode.AUTH_SMS_CODE_INVALID);
        }
        memoryStore.remove(key);
    }

    private void writeAuditLog(String phone, String scene, String ip, String provider, String status, String err) {
        if (jdbcTemplate == null) {
            return;
        }
        try {
            jdbcTemplate.update(
                    "INSERT INTO knows_sms_code_log (phone, scene, client_ip, provider, send_status, error_msg) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    KnowsJwtService.maskPhone(phone), scene, ip, provider, status, err);
        } catch (Exception e) {
            log.debug("写入 knows_sms_code_log 忽略异常: {}", e.getMessage());
        }
    }

    private static String codeKey(String phone, String scene) {
        return "auth:sms:code:" + scene + ":" + phone;
    }

    private static String errKey(String phone, String scene) {
        return "auth:sms:err:" + scene + ":" + phone;
    }

    private static String safeMsg(Throwable e) {
        String m = e == null || e.getMessage() == null ? "send_error" : e.getMessage();
        return m.length() > 240 ? m.substring(0, 240) : m;
    }

    private record MemoryEntry(String code, long expiresAtMs, int failedAttempts) {
    }

    public record SendResult(String maskedPhone, String scene, long ttlSeconds, long cooldownSeconds) {
    }
}
