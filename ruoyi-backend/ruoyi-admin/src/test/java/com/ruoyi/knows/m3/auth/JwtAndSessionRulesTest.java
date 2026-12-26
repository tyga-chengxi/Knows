package com.ruoyi.knows.m3.auth;

import com.ruoyi.knows.auth.KnowsJwtService;
import com.ruoyi.knows.auth.KnowsJwtService.AccessClaims;
import com.ruoyi.knows.contract.KnowsBizException;
import com.ruoyi.knows.contract.KnowsErrorCode;
import com.ruoyi.knows.domain.KnowsAuthSession;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import org.junit.jupiter.api.Test;

import java.util.Date;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M3 L1 纯逻辑测试：新版 Access JWT 签发与严格解析、Refresh SHA-256 哈希不可逆、跨端受众隔离与手机号校验脱敏。
 */
class JwtAndSessionRulesTest {

    private static final String TEST_SECRET = "m3-l1-unit-test-secret-0123456789abcdef0123456789";

    @Test
    void jwtService_shouldIssueAndParseV2ClaimsAndPassThroughLegacyToken() {
        KnowsJwtService jwtService = new KnowsJwtService(TEST_SECRET, 900L);
        String token = jwtService.issueAccessToken("sid-abc-1", 108L, KnowsAuthSession.CLIENT_WEB, 3);

        AccessClaims claims = jwtService.parseIfV2Token(token);
        assertNotNull(claims);
        assertEquals("sid-abc-1", claims.sessionId());
        assertEquals(108L, claims.userId());
        assertEquals(KnowsJwtService.AUD_WEB_C, claims.audience());
        assertEquals(KnowsAuthSession.CLIENT_WEB, claims.clientType());
        assertEquals(3, claims.tokenVersion());

        // 篡改签名在严格解析时必须拒绝
        String tampered = token.substring(0, token.length() - 4) + "xxxx";
        KnowsBizException badSig = assertThrows(KnowsBizException.class,
                () -> jwtService.parseV2TokenStrict(tampered));
        assertEquals(KnowsErrorCode.AUTH_REQUIRED, badSig.getErrorCode());

        // 旧版 RuoYi JWT（不含 sid 声明）parseIfV2Token 返回 null 透传旧过滤器
        String legacyJwt = Jwts.builder()
                .setClaims(Map.of("login_user_key", "legacy-uuid-1", "sub", "admin"))
                .signWith(SignatureAlgorithm.HS512, TEST_SECRET)
                .compact();
        assertNull(jwtService.parseIfV2Token(legacyJwt));

        // 过期 v2 JWT 必须抛 AUTH_TOKEN_EXPIRED
        String expiredV2 = Jwts.builder()
                .setClaims(new java.util.HashMap<>(Map.of("sid", "sid-exp", "uid", 108L, "aud", "knows-c", "ver", 1)))
                .setExpiration(new Date(System.currentTimeMillis() - 10_000L))
                .signWith(SignatureAlgorithm.HS512, TEST_SECRET)
                .compact();
        KnowsBizException expEx = assertThrows(KnowsBizException.class,
                () -> jwtService.parseIfV2Token(expiredV2));
        assertEquals(KnowsErrorCode.AUTH_TOKEN_EXPIRED, expEx.getErrorCode());
    }

    @Test
    void refreshTokenHash_shouldBe64HexDeterministicAndNeverContainPlaintext() {
        String raw1 = KnowsJwtService.generateRefreshToken();
        String raw2 = KnowsJwtService.generateRefreshToken();
        assertNotEquals(raw1, raw2);
        assertTrue(raw1.length() >= 32);

        String hash1a = KnowsJwtService.hashRefreshToken(raw1);
        String hash1b = KnowsJwtService.hashRefreshToken(raw1);
        assertEquals(hash1a, hash1b);
        assertEquals(64, hash1a.length());
        assertFalse(hash1a.contains(raw1));
    }

    @Test
    void audienceIsolation_shouldBlockConsumerAndMiniProgramFromAdminPaths() {
        assertFalse(KnowsJwtService.isAudienceAllowedForPath(KnowsJwtService.AUD_WEB_C, "/knows/ai/usage/summary"));
        assertFalse(KnowsJwtService.isAudienceAllowedForPath(KnowsJwtService.AUD_WEB_C, "/knows/knowledge/reconcile"));
        assertFalse(KnowsJwtService.isAudienceAllowedForPath(KnowsJwtService.AUD_MINI_PROGRAM, "/system/user/list"));
        assertFalse(KnowsJwtService.isAudienceAllowedForPath(KnowsJwtService.AUD_WEB_C, "/monitor/online/list"));

        assertTrue(KnowsJwtService.isAudienceAllowedForPath(KnowsJwtService.AUD_WEB_C, "/knows/sessions/s1/turns"));
        assertTrue(KnowsJwtService.isAudienceAllowedForPath(KnowsJwtService.AUD_MINI_PROGRAM, "/knows/turns/1/events"));
        assertTrue(KnowsJwtService.isAudienceAllowedForPath(KnowsJwtService.AUD_ADMIN, "/knows/ai/usage/summary"));
        assertTrue(KnowsJwtService.isAudienceAllowedForPath(KnowsJwtService.AUD_ADMIN, "/system/user/list"));
    }

    @Test
    void phoneValidationAndMasking_shouldEnforceFormatAndProtectPrivacy() {
        assertEquals("13812345678", KnowsJwtService.normalizeAndValidatePhone(" 13812345678 "));
        assertEquals("138****5678", KnowsJwtService.maskPhone("13812345678"));
        assertThrows(KnowsBizException.class, () -> KnowsJwtService.normalizeAndValidatePhone("12345"));
        assertThrows(KnowsBizException.class, () -> KnowsJwtService.normalizeAndValidatePhone("23812345678"));
    }
}
