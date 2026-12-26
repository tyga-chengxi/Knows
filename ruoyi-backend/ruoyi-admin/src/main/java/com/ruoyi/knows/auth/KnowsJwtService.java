package com.ruoyi.knows.auth;

import com.ruoyi.knows.config.KnowsAuthConfig;
import com.ruoyi.knows.contract.KnowsBizException;
import com.ruoyi.knows.contract.KnowsErrorCode;
import com.ruoyi.knows.domain.KnowsAuthSession;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Date;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * M3 多端 JWT 与 Refresh Token 工具服务（核心规则纯静态/无容器依赖，L1 可直接单测）。
 *
 * <p>新版 Access JWT 必含 {@code sid/uid/aud/client_type/ver}；
 * 无 {@code sid} 声明的旧版 RuoYi JWT 返回 {@code null} 供过滤链透传旧 {@code TokenService}。</p>
 */
@Component
public class KnowsJwtService {

    public static final String CLAIM_SID = "sid";
    public static final String CLAIM_UID = "uid";
    public static final String CLAIM_AUD = "aud";
    public static final String CLAIM_CLIENT_TYPE = "client_type";
    public static final String CLAIM_VER = "ver";

    public static final String AUD_WEB_C = "knows-c";
    public static final String AUD_ADMIN = "knows-admin";
    public static final String AUD_MINI_PROGRAM = "knows-mp";

    private static final Pattern PHONE_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private static final List<String> ADMIN_ONLY_PREFIXES = List.of(
            "/system/",
            "/monitor/",
            "/tool/",
            "/knows/ai/usage",
            "/knows/knowledge/reconcile",
            "/knows/knowledge/reindexVector"
    );

    private final String secret;
    private final long accessTtlSeconds;

    @Autowired
    public KnowsJwtService(@Value("${token.secret}") String secret, KnowsAuthConfig authConfig) {
        this(secret, authConfig == null ? 900L : authConfig.getAccessTtlSeconds());
    }

    /** 供 L1 纯逻辑单测直接构造 */
    public KnowsJwtService(String secret, long accessTtlSeconds) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException("JWT secret 不能为空");
        }
        this.secret = secret;
        this.accessTtlSeconds = Math.max(60L, accessTtlSeconds);
    }

    /** 签发新版 Access JWT */
    public String issueAccessToken(String sessionId, Long userId, String clientType, int tokenVersion) {
        if (sessionId == null || sessionId.isBlank() || userId == null || userId <= 0) {
            throw new IllegalArgumentException("sessionId 与 userId 不能为空");
        }
        String normalizedClient = normalizeClientType(clientType);
        String audience = resolveAudience(normalizedClient);
        long nowMs = System.currentTimeMillis();
        Date issuedAt = new Date(nowMs);
        Date expiresAt = new Date(nowMs + accessTtlSeconds * 1000L);

        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put(CLAIM_SID, sessionId);
        claims.put(CLAIM_UID, userId);
        claims.put(CLAIM_AUD, audience);
        claims.put(CLAIM_CLIENT_TYPE, normalizedClient);
        claims.put(CLAIM_VER, Math.max(1, tokenVersion));

        return Jwts.builder()
                .setClaims(claims)
                .setIssuedAt(issuedAt)
                .setExpiration(expiresAt)
                .signWith(SignatureAlgorithm.HS512, secret)
                .compact();
    }

    /**
     * 解析新版 Access JWT：
     * - 无 {@code sid} 声明（旧版 RuoYi JWT）返回 {@code null}，由旧过滤器兼容处理；
     * - 过期抛 {@link KnowsErrorCode#AUTH_TOKEN_EXPIRED}；
     * - 签名篡改或格式非法抛 {@link KnowsErrorCode#AUTH_REQUIRED}。
     */
    public AccessClaims parseIfV2Token(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            Claims claims = Jwts.parser()
                    .setSigningKey(secret)
                    .parseClaimsJws(token)
                    .getBody();
            Object sidObj = claims.get(CLAIM_SID);
            if (sidObj == null || String.valueOf(sidObj).isBlank()) {
                return null;
            }
            Long uid = toLong(claims.get(CLAIM_UID));
            Integer ver = toInt(claims.get(CLAIM_VER));
            String aud = claims.get(CLAIM_AUD) == null ? "" : String.valueOf(claims.get(CLAIM_AUD));
            String clientType = claims.get(CLAIM_CLIENT_TYPE) == null
                    ? KnowsAuthSession.CLIENT_WEB : String.valueOf(claims.get(CLAIM_CLIENT_TYPE));
            if (uid == null || uid <= 0) {
                throw new KnowsBizException(KnowsErrorCode.AUTH_REQUIRED);
            }
            return new AccessClaims(String.valueOf(sidObj), uid, aud, clientType, ver == null ? 1 : ver,
                    claims.getExpiration());
        } catch (ExpiredJwtException e) {
            Claims expired = e.getClaims();
            if (expired != null && expired.get(CLAIM_SID) != null) {
                throw new KnowsBizException(KnowsErrorCode.AUTH_TOKEN_EXPIRED);
            }
            return null;
        } catch (JwtException | IllegalArgumentException e) {
            // 可能是旧格式或非法 Token；若头段明显为新版结构则拒之，否则留给旧过滤器统一返回 401
            return null;
        }
    }

    /** 严格解析新版 Access JWT（供单测与明确要求 v2 的入口使用） */
    public AccessClaims parseV2TokenStrict(String token) {
        if (token == null || token.isBlank()) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_REQUIRED);
        }
        try {
            Claims claims = Jwts.parser()
                    .setSigningKey(secret)
                    .parseClaimsJws(token)
                    .getBody();
            Object sidObj = claims.get(CLAIM_SID);
            Long uid = toLong(claims.get(CLAIM_UID));
            if (sidObj == null || String.valueOf(sidObj).isBlank() || uid == null || uid <= 0) {
                throw new KnowsBizException(KnowsErrorCode.AUTH_REQUIRED);
            }
            Integer ver = toInt(claims.get(CLAIM_VER));
            String aud = claims.get(CLAIM_AUD) == null ? "" : String.valueOf(claims.get(CLAIM_AUD));
            String clientType = claims.get(CLAIM_CLIENT_TYPE) == null
                    ? KnowsAuthSession.CLIENT_WEB : String.valueOf(claims.get(CLAIM_CLIENT_TYPE));
            return new AccessClaims(String.valueOf(sidObj), uid, aud, clientType, ver == null ? 1 : ver,
                    claims.getExpiration());
        } catch (ExpiredJwtException e) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_TOKEN_EXPIRED);
        } catch (JwtException | IllegalArgumentException e) {
            throw new KnowsBizException(KnowsErrorCode.AUTH_REQUIRED);
        }
    }

    /** 生成 256-bit 随机 URL-safe Refresh Token（明文仅下发一次，服务端永不落库明文） */
    public static String generateRefreshToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 计算 Refresh Token 的 64 位小写 SHA-256 哈希 */
    public static String hashRefreshToken(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new IllegalArgumentException("refreshToken 不能为空");
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(rawRefreshToken.trim().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 端类型规范化 */
    public static String normalizeClientType(String raw) {
        if (raw == null || raw.isBlank()) {
            return KnowsAuthSession.CLIENT_WEB;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        return switch (norm) {
            case KnowsAuthSession.CLIENT_ADMIN -> KnowsAuthSession.CLIENT_ADMIN;
            case KnowsAuthSession.CLIENT_MINI_PROGRAM, "mp", "wechat_mp" -> KnowsAuthSession.CLIENT_MINI_PROGRAM;
            default -> KnowsAuthSession.CLIENT_WEB;
        };
    }

    /** 端类型映射 JWT 受众 aud */
    public static String resolveAudience(String clientType) {
        String norm = normalizeClientType(clientType);
        return switch (norm) {
            case KnowsAuthSession.CLIENT_ADMIN -> AUD_ADMIN;
            case KnowsAuthSession.CLIENT_MINI_PROGRAM -> AUD_MINI_PROGRAM;
            default -> AUD_WEB_C;
        };
    }

    /** 受众隔离判定：C 端 / 小程序 Token 严禁访问后台专属路径（管理端 aud=knows-admin 放行） */
    public static boolean isAudienceAllowedForPath(String audience, String requestUri) {
        if (requestUri == null || requestUri.isBlank()) {
            return true;
        }
        if (AUD_ADMIN.equals(audience)) {
            return true;
        }
        for (String prefix : ADMIN_ONLY_PREFIXES) {
            if (requestUri.equals(prefix) || requestUri.startsWith(prefix)) {
                return false;
            }
        }
        return true;
    }

    /** 手机号格式校验（中国大陆 11 位） */
    public static String normalizeAndValidatePhone(String raw) {
        if (raw == null) {
            throw new KnowsBizException(KnowsErrorCode.VALIDATION_FAILED, "手机号不能为空");
        }
        String normalized = raw.trim();
        if (!PHONE_PATTERN.matcher(normalized).matches()) {
            throw new KnowsBizException(KnowsErrorCode.VALIDATION_FAILED, "手机号格式不正确");
        }
        return normalized;
    }

    /** 手机号日志脱敏：138****1234 */
    public static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return "***";
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    private static Long toLong(Object val) {
        if (val instanceof Number n) return n.longValue();
        if (val == null) return null;
        try {
            return Long.valueOf(String.valueOf(val));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer toInt(Object val) {
        if (val instanceof Number n) return n.intValue();
        if (val == null) return null;
        try {
            return Integer.valueOf(String.valueOf(val));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public record AccessClaims(
            String sessionId,
            Long userId,
            String audience,
            String clientType,
            int tokenVersion,
            Date expiresAt
    ) {
    }
}
