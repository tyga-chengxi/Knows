package com.ruoyi.knows.auth;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.knows.config.KnowsAuthConfig;
import com.ruoyi.knows.contract.KnowsBizException;
import com.ruoyi.knows.contract.KnowsErrorCode;
import com.ruoyi.knows.domain.KnowsAccount;
import com.ruoyi.knows.domain.KnowsAuthSession;
import com.ruoyi.knows.mapper.KnowsAccountMapper;
import com.ruoyi.knows.mapper.KnowsAuthSessionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/**
 * M3 服务端认证会话与 Refresh 轮换/重放撤销服务。
 *
 * <p>以 MySQL {@code knows_auth_session} 为唯一事实源，配合 redis-core 短缓存与撤销短键实现毫秒级撤销；
 * 检测到已轮换旧 Refresh Token 重放时立即撤销同一 {@code refresh_family_id} 全家族会话。</p>
 */
@Service
public class KnowsAuthSessionService {

    private static final Logger log = LoggerFactory.getLogger(KnowsAuthSessionService.class);
    private static final Duration SESSION_CACHE_TTL = Duration.ofSeconds(120);

    private final KnowsAuthSessionMapper sessionMapper;
    private final KnowsAccountMapper accountMapper;
    private final KnowsJwtService jwtService;
    private final KnowsAuthConfig authConfig;
    private final KnowsAuthRevocationBus revocationBus;
    private final StringRedisTemplate coreTemplate;

    public KnowsAuthSessionService(KnowsAuthSessionMapper sessionMapper,
                                   KnowsAccountMapper accountMapper,
                                   KnowsJwtService jwtService,
                                   KnowsAuthConfig authConfig,
                                   KnowsAuthRevocationBus revocationBus,
                                   @Qualifier("knowsCoreStringRedisTemplate") StringRedisTemplate coreTemplate) {
        this.sessionMapper = sessionMapper;
        this.accountMapper = accountMapper;
        this.jwtService = jwtService;
        this.authConfig = authConfig;
        this.revocationBus = revocationBus;
        this.coreTemplate = coreTemplate;
    }

    /** 签发新会话（超设备上限时自动淘汰最早会话） */
    @Transactional(rollbackFor = Exception.class)
    public IssuedSession issueSession(Long userId, String clientType, String deviceId, String ip, String ua) {
        String normalizedClient = KnowsJwtService.normalizeClientType(clientType);
        Date now = new Date();
        int maxSessions = authConfig == null ? 5 : Math.max(1, authConfig.getMaxSessionsPerUser());
        List<KnowsAuthSession> active = sessionMapper.selectActiveByUserId(userId, now);
        if (active != null && active.size() >= maxSessions) {
            for (int i = maxSessions - 1; i < active.size(); i++) {
                KnowsAuthSession oldest = active.get(i);
                sessionMapper.revokeBySession(oldest.getSessionId(), userId, "max_sessions_evict", now);
                markSessionRevokedInRedis(oldest.getSessionId());
                revocationBus.publish(userId, oldest.getSessionId(), "max_sessions_evict");
            }
        }

        int tokenVersion = resolveTokenVersion(userId);
        String sessionId = UUID.randomUUID().toString().replace("-", "");
        String familyId = UUID.randomUUID().toString().replace("-", "");
        String rawRefresh = KnowsJwtService.generateRefreshToken();
        String refreshHash = KnowsJwtService.hashRefreshToken(rawRefresh);

        long refreshTtlMs = (authConfig == null ? 604800L : Math.max(300L, authConfig.getRefreshTtlSeconds())) * 1000L;
        long absTtlMs = (authConfig == null ? 2592000L : Math.max(refreshTtlMs / 1000L, authConfig.getRefreshAbsoluteTtlSeconds())) * 1000L;

        KnowsAuthSession entity = new KnowsAuthSession();
        entity.setSessionId(sessionId);
        entity.setUserId(userId);
        entity.setClientType(normalizedClient);
        entity.setDeviceId(truncate(deviceId == null ? "" : deviceId.trim(), 128));
        entity.setRefreshFamilyId(familyId);
        entity.setRefreshHash(refreshHash);
        entity.setTokenVersion(tokenVersion);
        entity.setIssuedAt(now);
        entity.setExpiresAt(new Date(now.getTime() + refreshTtlMs));
        entity.setAbsoluteExpiresAt(new Date(now.getTime() + absTtlMs));
        entity.setLastSeenAt(now);
        entity.setIp(truncate(ip == null ? "" : ip.trim(), 64));
        entity.setUa(truncate(ua == null ? "" : ua.trim(), 255));
        sessionMapper.insert(entity);

        String accessToken = jwtService.issueAccessToken(sessionId, userId, normalizedClient, tokenVersion);
        cacheActiveSession(sessionId, userId, tokenVersion, normalizedClient);
        return new IssuedSession(sessionId, userId, normalizedClient, accessToken, rawRefresh,
                authConfig == null ? 900L : authConfig.getAccessTtlSeconds());
    }

    /**
     * 刷新会话并轮换 Refresh Token；检测到旧 Refresh 重放立即撤销整个 family 并抛 401 AUTH_REFRESH_REPLAY。
     */
    @Transactional(rollbackFor = Exception.class)
    public IssuedSession rotateRefresh(String rawRefreshToken, String expectedClientType, String ip, String ua) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_REQUIRED);
        }
        String presentedHash = KnowsJwtService.hashRefreshToken(rawRefreshToken);
        Date now = new Date();
        KnowsAuthSession session = sessionMapper.selectByRefreshHash(presentedHash);

        if (session == null) {
            KnowsAuthSession replayed = sessionMapper.selectByPrevRefreshHash(presentedHash);
            if (replayed != null) {
                log.error("[AUTH_SECURITY] 检测到已轮换 Refresh Token 重放，撤销全家族 family={} userId={} ip={}",
                        replayed.getRefreshFamilyId(), replayed.getUserId(), ip);
                revokeFamily(replayed.getRefreshFamilyId(), replayed.getUserId(), "replay");
                throw new KnowsBizException(KnowsErrorCode.AUTH_REFRESH_REPLAY);
            }
            throw new KnowsBizException(KnowsErrorCode.AUTH_SESSION_REVOKED);
        }

        if (session.getRevokedAt() != null) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_SESSION_REVOKED);
        }
        if ((session.getExpiresAt() != null && session.getExpiresAt().before(now))
                || (session.getAbsoluteExpiresAt() != null && session.getAbsoluteExpiresAt().before(now))) {
            sessionMapper.revokeBySession(session.getSessionId(), session.getUserId(), "expired", now);
            markSessionRevokedInRedis(session.getSessionId());
            throw new KnowsBizException(KnowsErrorCode.AUTH_TOKEN_EXPIRED);
        }
        if (expectedClientType != null && !expectedClientType.isBlank()
                && !KnowsJwtService.normalizeClientType(expectedClientType).equals(session.getClientType())) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_AUDIENCE_MISMATCH);
        }

        int currentVersion = resolveTokenVersion(session.getUserId());
        if (session.getTokenVersion() != null && session.getTokenVersion() < currentVersion) {
            sessionMapper.revokeBySession(session.getSessionId(), session.getUserId(), "version_mismatch", now);
            markSessionRevokedInRedis(session.getSessionId());
            throw new KnowsBizException(KnowsErrorCode.AUTH_SESSION_REVOKED);
        }

        String newRefresh = KnowsJwtService.generateRefreshToken();
        String newHash = KnowsJwtService.hashRefreshToken(newRefresh);
        long refreshTtlMs = (authConfig == null ? 604800L : Math.max(300L, authConfig.getRefreshTtlSeconds())) * 1000L;
        Date nextExpires = new Date(Math.min(now.getTime() + refreshTtlMs, session.getAbsoluteExpiresAt().getTime()));

        int updated = sessionMapper.rotateRefreshHash(session.getSessionId(), presentedHash, newHash, nextExpires, now);
        if (updated != 1) {
            // 并发轮换竞争视为重放风险，安全起见撤销全家族
            revokeFamily(session.getRefreshFamilyId(), session.getUserId(), "concurrent_replay");
            throw new KnowsBizException(KnowsErrorCode.AUTH_REFRESH_REPLAY);
        }

        String newAccess = jwtService.issueAccessToken(
                session.getSessionId(), session.getUserId(), session.getClientType(), currentVersion);
        cacheActiveSession(session.getSessionId(), session.getUserId(), currentVersion, session.getClientType());
        return new IssuedSession(session.getSessionId(), session.getUserId(), session.getClientType(),
                newAccess, newRefresh, authConfig == null ? 900L : authConfig.getAccessTtlSeconds());
    }

    /** 每次请求校验新版 Access JWT 对应会话未撤销（Redis 撤销键/短缓存 + DB 回源） */
    public void verifySessionActive(KnowsJwtService.AccessClaims claims) {
        if (claims == null || claims.sessionId() == null || claims.userId() == null) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_REQUIRED);
        }
        if (isRevokedInRedis(claims.sessionId())) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_SESSION_REVOKED);
        }
        Integer cachedMinVer = readCachedTokenVersion(claims.userId());
        if (cachedMinVer != null && claims.tokenVersion() < cachedMinVer) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_SESSION_REVOKED);
        }
        if (isActiveInShortCache(claims)) {
            return;
        }

        KnowsAuthSession session = sessionMapper.selectById(claims.sessionId());
        Date now = new Date();
        if (session == null
                || !"0".equals(session.getDelFlag())
                || !claims.userId().equals(session.getUserId())
                || session.getRevokedAt() != null
                || (session.getExpiresAt() != null && session.getExpiresAt().before(now))
                || (session.getAbsoluteExpiresAt() != null && session.getAbsoluteExpiresAt().before(now))) {
            markSessionRevokedInRedis(claims.sessionId());
            throw new KnowsBizException(KnowsErrorCode.AUTH_SESSION_REVOKED);
        }
        int dbVersion = resolveTokenVersion(claims.userId());
        if (claims.tokenVersion() < dbVersion) {
            markSessionRevokedInRedis(claims.sessionId());
            throw new KnowsBizException(KnowsErrorCode.AUTH_SESSION_REVOKED);
        }
        cacheActiveSession(claims.sessionId(), claims.userId(), dbVersion, session.getClientType());
    }

    /** 查询本人活跃设备列表（不含 refresh_hash） */
    public List<SessionSummary> listActiveSessions(Long userId, String currentSessionId) {
        List<KnowsAuthSession> rows = sessionMapper.selectActiveByUserId(userId, new Date());
        List<SessionSummary> out = new ArrayList<>();
        if (rows == null) {
            return out;
        }
        for (KnowsAuthSession row : rows) {
            out.add(new SessionSummary(
                    row.getSessionId(),
                    row.getClientType(),
                    row.getDeviceId(),
                    row.getIp(),
                    row.getUa(),
                    row.getIssuedAt(),
                    row.getLastSeenAt(),
                    row.getExpiresAt(),
                    row.getSessionId().equals(currentSessionId)
            ));
        }
        return out;
    }

    /** 撤销本人单个设备会话并即时广播断流 */
    public boolean revokeSession(Long userId, String sessionId, String reason) {
        if (userId == null || sessionId == null || sessionId.isBlank()) {
            return false;
        }
        int rows = sessionMapper.revokeBySession(sessionId, userId, reason == null ? "kick" : reason, new Date());
        markSessionRevokedInRedis(sessionId);
        revocationBus.publish(userId, sessionId, reason == null ? "kick" : reason);
        return rows > 0;
    }

    /** 撤销用户全部设备会话、递增 tokenVersion 并广播全量断流 */
    @Transactional(rollbackFor = Exception.class)
    public int revokeAllSessions(Long userId, String reason) {
        if (userId == null) {
            return 0;
        }
        int rows = sessionMapper.revokeAllByUser(userId, reason == null ? "revoke_all" : reason, new Date());
        bumpTokenVersion(userId);
        revocationBus.publish(userId, null, reason == null ? "revoke_all" : reason);
        return rows;
    }

    /** 撤销同一 refresh_family_id 全部会话并递增用户版本号 */
    public void revokeFamily(String familyId, Long userId, String reason) {
        if (familyId != null && !familyId.isBlank()) {
            sessionMapper.revokeByFamily(familyId, reason, new Date());
        }
        if (userId != null) {
            bumpTokenVersion(userId);
            revocationBus.publish(userId, null, reason);
        }
    }

    /** 递增用户 tokenVersion（用于改密、封禁、全量下线）并写 Redis 立即生效 */
    public int bumpTokenVersion(Long userId) {
        if (userId == null) {
            return 1;
        }
        int updated = accountMapper.incrementTokenVersion(userId);
        int nextVer;
        if (updated > 0) {
            nextVer = resolveTokenVersion(userId);
        } else {
            Integer cached = readCachedTokenVersion(userId);
            nextVer = (cached == null ? 1 : cached) + 1;
        }
        writeCachedTokenVersion(userId, nextVer);
        return nextVer;
    }

    public int resolveTokenVersion(Long userId) {
        if (userId == null) {
            return 1;
        }
        KnowsAccount acc = accountMapper.selectOne(new LambdaQueryWrapper<KnowsAccount>()
                .eq(KnowsAccount::getUserId, userId)
                .last("LIMIT 1"));
        int dbVer = (acc != null && acc.getTokenVersion() != null && acc.getTokenVersion() > 0)
                ? acc.getTokenVersion() : 1;
        Integer cached = readCachedTokenVersion(userId);
        return cached != null && cached > dbVer ? cached : dbVer;
    }

    private void markSessionRevokedInRedis(String sessionId) {
        if (coreTemplate == null || sessionId == null) {
            return;
        }
        try {
            long ttl = Math.max(900L, (authConfig == null ? 900L : authConfig.getAccessTtlSeconds()) + 300L);
            coreTemplate.opsForValue().set(revokedKey(sessionId), "1", Duration.ofSeconds(ttl));
            coreTemplate.delete(activeCacheKey(sessionId));
        } catch (Exception e) {
            log.warn("写 Redis 会话撤销标记失败 sid={}: {}", sessionId, e.getMessage());
        }
    }

    private boolean isRevokedInRedis(String sessionId) {
        if (coreTemplate == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(coreTemplate.hasKey(revokedKey(sessionId)));
        } catch (Exception e) {
            return false;
        }
    }

    private void cacheActiveSession(String sid, Long userId, int ver, String clientType) {
        if (coreTemplate == null) {
            return;
        }
        try {
            String val = userId + ":" + ver + ":" + clientType;
            coreTemplate.opsForValue().set(activeCacheKey(sid), val, SESSION_CACHE_TTL);
            coreTemplate.delete(revokedKey(sid));
        } catch (Exception ignored) {
            // 短缓存写失败不影响 DB 真源
        }
    }

    private boolean isActiveInShortCache(KnowsJwtService.AccessClaims claims) {
        if (coreTemplate == null) {
            return false;
        }
        try {
            String val = coreTemplate.opsForValue().get(activeCacheKey(claims.sessionId()));
            if (val == null || val.isBlank()) {
                return false;
            }
            String[] parts = val.split(":");
            if (parts.length < 3) {
                return false;
            }
            long uid = Long.parseLong(parts[0]);
            int ver = Integer.parseInt(parts[1]);
            return uid == claims.userId() && claims.tokenVersion() >= ver;
        } catch (Exception e) {
            return false;
        }
    }

    private Integer readCachedTokenVersion(Long userId) {
        if (coreTemplate == null || userId == null) {
            return null;
        }
        try {
            String v = coreTemplate.opsForValue().get(userVerKey(userId));
            return v == null || v.isBlank() ? null : Integer.valueOf(v.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private void writeCachedTokenVersion(Long userId, int version) {
        if (coreTemplate == null || userId == null) {
            return;
        }
        try {
            long ttl = Math.max(1800L, (authConfig == null ? 900L : authConfig.getAccessTtlSeconds()) + 600L);
            coreTemplate.opsForValue().set(userVerKey(userId), String.valueOf(version), Duration.ofSeconds(ttl));
        } catch (Exception e) {
            log.warn("写 Redis 用户版本键失败 userId={}: {}", userId, e.getMessage());
        }
    }

    private static String revokedKey(String sid) {
        return "auth:revoked:sid:" + sid;
    }

    private static String activeCacheKey(String sid) {
        return "auth:sid:" + sid;
    }

    private static String userVerKey(Long userId) {
        return "auth:ver:" + userId;
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    public record IssuedSession(
            String sessionId,
            Long userId,
            String clientType,
            String accessToken,
            String refreshToken,
            long expiresInSeconds
    ) {
    }

    public record SessionSummary(
            String sessionId,
            String clientType,
            String deviceId,
            String ip,
            String ua,
            Date issuedAt,
            Date lastSeenAt,
            Date expiresAt,
            boolean current
    ) {
    }
}
