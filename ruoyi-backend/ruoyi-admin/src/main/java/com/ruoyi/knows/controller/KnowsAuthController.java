package com.ruoyi.knows.controller;

import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.ip.IpUtils;
import com.ruoyi.knows.auth.KnowsAccountAuthService;
import com.ruoyi.knows.auth.KnowsAuthSessionFilter;
import com.ruoyi.knows.auth.KnowsAuthSessionService;
import com.ruoyi.knows.auth.KnowsJwtService;
import com.ruoyi.knows.auth.SmsCodeService;
import com.ruoyi.knows.config.KnowsAuthConfig;
import com.ruoyi.knows.contract.KnowsBizException;
import com.ruoyi.knows.contract.KnowsErrorCode;
import com.ruoyi.knows.domain.KnowsAuthSession;
import com.ruoyi.knows.ratelimit.KnowsRateLimit;
import com.ruoyi.knows.ratelimit.RateLimitDimension;
import com.ruoyi.knows.ratelimit.RateLimitFailureMode;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * M3 多端统一账号与服务端会话控制器（Web / 管理端 / 微信小程序共用，预算 < 300 行）。
 *
 * <p>Web 与管理端 Refresh Token 走 HttpOnly Cookie（{@code KNOWS_C_REFRESH} / {@code KNOWS_ADMIN_REFRESH}）
 * 并校验 CSRF/Origin；小程序端（{@code X-Client-Type: mini_program}）Refresh Token 走响应体。</p>
 */
@RestController
@RequestMapping("/knows/auth")
public class KnowsAuthController extends BaseController {

    private final SmsCodeService smsCodeService;
    private final KnowsAccountAuthService accountAuthService;
    private final KnowsAuthSessionService sessionService;
    private final KnowsAuthConfig authConfig;

    public KnowsAuthController(SmsCodeService smsCodeService,
                               KnowsAccountAuthService accountAuthService,
                               KnowsAuthSessionService sessionService,
                               KnowsAuthConfig authConfig) {
        this.smsCodeService = smsCodeService;
        this.accountAuthService = accountAuthService;
        this.sessionService = sessionService;
        this.authConfig = authConfig;
    }

    /** 发送 6 位短信验证码（IP + 手机号双桶限流） */
    @KnowsRateLimit(rule = "auth", dimension = RateLimitDimension.ACCOUNT_OR_IP, windowSeconds = 60, maxRequests = 15, failureMode = RateLimitFailureMode.FAIL_CLOSED, keyParam = "phone")
    @PreAuthorize("permitAll()")
    @PostMapping("/sms/send")
    public AjaxResult sendSms(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String phone = str(body, "phone");
        String scene = str(body, "scene");
        return success(smsCodeService.sendCode(phone, scene, IpUtils.getIpAddr(request)));
    }

    /** 手机号 + 短信验证码登录（首次自动建号） */
    @KnowsRateLimit(rule = "auth", dimension = RateLimitDimension.ACCOUNT_OR_IP, windowSeconds = 60, maxRequests = 15, failureMode = RateLimitFailureMode.FAIL_CLOSED, keyParam = "phone")
    @PreAuthorize("permitAll()")
    @PostMapping("/login/phone")
    public AjaxResult loginByPhone(@RequestBody Map<String, Object> body,
                                   @RequestHeader(value = "X-Client-Type", required = false) String headerClientType,
                                   HttpServletRequest request, HttpServletResponse response) {
        String clientType = resolveClientType(headerClientType, str(body, "clientType"));
        KnowsAuthSessionService.IssuedSession issued = accountAuthService.loginByPhoneCode(
                str(body, "phone"), str(body, "code"), clientType,
                str(body, "deviceId"), IpUtils.getIpAddr(request), request.getHeader("User-Agent"));
        return success(formatIssuedResponse(issued, response));
    }

    /** 手机号/用户名 + 密码登录 */
    @KnowsRateLimit(rule = "auth", dimension = RateLimitDimension.ACCOUNT_OR_IP, windowSeconds = 60, maxRequests = 15, failureMode = RateLimitFailureMode.FAIL_CLOSED, keyParam = "phone")
    @PreAuthorize("permitAll()")
    @PostMapping("/login/password")
    public AjaxResult loginByPassword(@RequestBody Map<String, Object> body,
                                      @RequestHeader(value = "X-Client-Type", required = false) String headerClientType,
                                      HttpServletRequest request, HttpServletResponse response) {
        String clientType = resolveClientType(headerClientType, str(body, "clientType"));
        String identifier = str(body, "phone");
        if (identifier == null || identifier.isBlank()) identifier = str(body, "username");
        KnowsAuthSessionService.IssuedSession issued = accountAuthService.loginByPassword(
                identifier, str(body, "password"), clientType,
                str(body, "deviceId"), IpUtils.getIpAddr(request), request.getHeader("User-Agent"));
        return success(formatIssuedResponse(issued, response));
    }

    /** 微信小程序 code 登录（服务端换取 openid/unionid 与手机号） */
    @KnowsRateLimit(rule = "auth", dimension = RateLimitDimension.IP, windowSeconds = 60, maxRequests = 20, failureMode = RateLimitFailureMode.FAIL_CLOSED)
    @PreAuthorize("permitAll()")
    @PostMapping("/wx/login")
    public AjaxResult loginByWeChat(@RequestBody Map<String, Object> body,
                                    HttpServletRequest request, HttpServletResponse response) {
        KnowsAccountAuthService.WeChatLoginResult res = accountAuthService.loginByWeChatCode(
                str(body, "code"), str(body, "phoneCode"), str(body, "deviceId"),
                IpUtils.getIpAddr(request), request.getHeader("User-Agent"));
        if (res.bindRequired()) return success(Map.of("bindRequired", true, "pendingOpenId", res.pendingOpenId()));
        Map<String, Object> payload = formatIssuedResponse(res.session(), response);
        payload.put("bindRequired", false);
        return success(payload);
    }

    /** 刷新 Access Token 并轮换 Refresh Token（Web/管理端读 HttpOnly Cookie + CSRF，小程序读请求体） */
    @KnowsRateLimit(rule = "auth", dimension = RateLimitDimension.IP, windowSeconds = 60, maxRequests = 30, failureMode = RateLimitFailureMode.FAIL_CLOSED)
    @PreAuthorize("permitAll()")
    @PostMapping("/refresh")
    public AjaxResult refresh(@RequestBody(required = false) Map<String, Object> body,
                              @RequestHeader(value = "X-Client-Type", required = false) String headerClientType,
                              HttpServletRequest request, HttpServletResponse response) {
        String clientType = resolveClientType(headerClientType, str(body, "clientType"));
        String rawRefresh;
        if (KnowsAuthSession.CLIENT_MINI_PROGRAM.equals(clientType)) {
            rawRefresh = str(body, "refreshToken");
        } else {
            verifyBrowserCsrf(request);
            rawRefresh = readRefreshCookie(request, clientType);
        }
        KnowsAuthSessionService.IssuedSession rotated = sessionService.rotateRefresh(
                rawRefresh, clientType, IpUtils.getIpAddr(request), request.getHeader("User-Agent"));
        return success(formatIssuedResponse(rotated, response));
    }

    /** 登出当前设备会话（撤销会话 + 清 Refresh Cookie + 即时断流 SSE） */
    @PreAuthorize("isAuthenticated()")
    @PostMapping("/logout")
    public AjaxResult logout(HttpServletRequest request, HttpServletResponse response) {
        Long userId = SecurityUtils.getUserId();
        String sid = resolveCurrentSessionId(request);
        String clientType = resolveCurrentClientType(request);
        if (sid != null && !sid.isBlank()) {
            sessionService.revokeSession(userId, sid, "logout");
        }
        if (!KnowsAuthSession.CLIENT_MINI_PROGRAM.equals(clientType)) {
            clearRefreshCookie(response, clientType);
        }
        return success(Map.of("revoked", true));
    }

    /** 查询本人全部活跃设备会话 */
    @PreAuthorize("isAuthenticated()")
    @GetMapping("/sessions")
    public AjaxResult listSessions(HttpServletRequest request) {
        Long userId = SecurityUtils.getUserId();
        return success(sessionService.listActiveSessions(userId, resolveCurrentSessionId(request)));
    }

    /** 踢下线本人单个设备会话 */
    @KnowsRateLimit(rule = "admin-write", dimension = RateLimitDimension.USER, windowSeconds = 60, maxRequests = 30)
    @PreAuthorize("isAuthenticated()")
    @DeleteMapping("/sessions/{sessionId}")
    public AjaxResult revokeSession(@PathVariable String sessionId) {
        return success(Map.of("sessionId", sessionId, "revoked", sessionService.revokeSession(SecurityUtils.getUserId(), sessionId, "kick")));
    }

    /** 全部设备下线（递增 tokenVersion + 广播断流所有活跃 SSE） */
    @KnowsRateLimit(rule = "admin-write", dimension = RateLimitDimension.USER, windowSeconds = 60, maxRequests = 10)
    @PreAuthorize("isAuthenticated()")
    @PostMapping("/sessions/revoke-all")
    public AjaxResult revokeAll(HttpServletRequest request, HttpServletResponse response) {
        int count = sessionService.revokeAllSessions(SecurityUtils.getUserId(), "revoke_all");
        clearRefreshCookie(response, KnowsAuthSession.CLIENT_WEB);
        clearRefreshCookie(response, KnowsAuthSession.CLIENT_ADMIN);
        return success(Map.of("revokedCount", count));
    }

    /** 绑定或换绑手机号 */
    @PreAuthorize("isAuthenticated()")
    @PostMapping("/phone/bind")
    public AjaxResult bindPhone(@RequestBody Map<String, Object> body) {
        String masked = accountAuthService.bindPhone(
                SecurityUtils.getUserId(), str(body, "phone"), str(body, "code"), str(body, "scene"));
        return success(Map.of("maskedPhone", masked));
    }

    private Map<String, Object> formatIssuedResponse(KnowsAuthSessionService.IssuedSession issued,
                                                     HttpServletResponse response) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accessToken", issued.accessToken());
        data.put("expiresIn", issued.expiresInSeconds());
        data.put("sessionId", issued.sessionId());
        data.put("clientType", issued.clientType());
        data.put("userId", issued.userId());
        if (KnowsAuthSession.CLIENT_MINI_PROGRAM.equals(issued.clientType())) {
            data.put("refreshToken", issued.refreshToken());
        } else {
            writeRefreshCookie(response, issued.clientType(), issued.refreshToken());
        }
        return data;
    }

    private void writeRefreshCookie(HttpServletResponse response, String clientType, String refreshToken) {
        String name = cookieName(clientType);
        long maxAge = authConfig == null ? 604800L : Math.max(300L, authConfig.getRefreshTtlSeconds());
        ResponseCookie cookie = ResponseCookie.from(name, refreshToken)
                .httpOnly(true)
                .secure(authConfig != null && authConfig.isCookieSecure())
                .sameSite(authConfig == null ? "Lax" : authConfig.getCookieSameSite())
                .path(authConfig == null ? "/" : authConfig.getCookiePath())
                .maxAge(Duration.ofSeconds(maxAge))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearRefreshCookie(HttpServletResponse response, String clientType) {
        ResponseCookie cookie = ResponseCookie.from(cookieName(clientType), "")
                .httpOnly(true)
                .secure(authConfig != null && authConfig.isCookieSecure())
                .sameSite(authConfig == null ? "Lax" : authConfig.getCookieSameSite())
                .path(authConfig == null ? "/" : authConfig.getCookiePath())
                .maxAge(Duration.ZERO)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private String readRefreshCookie(HttpServletRequest request, String clientType) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        String target = cookieName(clientType);
        for (Cookie c : cookies) {
            if (target.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }

    private void verifyBrowserCsrf(HttpServletRequest request) {
        String csrf = request.getHeader("X-Knows-Csrf");
        String xrw = request.getHeader("X-Requested-With");
        if ((csrf == null || csrf.isBlank()) && (xrw == null || xrw.isBlank())) {
            throw new KnowsBizException(KnowsErrorCode.PERM_DENIED, "缺少 CSRF 校验请求头");
        }
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank()) {
            String host = request.getHeader("Host");
            if (host != null && !host.isBlank() && !origin.contains(host)) {
                throw new KnowsBizException(KnowsErrorCode.PERM_DENIED, "非法跨源刷新请求");
            }
        }
    }

    private String cookieName(String clientType) {
        if (KnowsAuthSession.CLIENT_ADMIN.equals(clientType)) {
            return authConfig == null ? "KNOWS_ADMIN_REFRESH" : authConfig.getAdminRefreshCookieName();
        }
        return authConfig == null ? "KNOWS_C_REFRESH" : authConfig.getWebRefreshCookieName();
    }

    private static String resolveClientType(String header, String bodyVal) {
        String raw = (header != null && !header.isBlank()) ? header : bodyVal;
        return KnowsJwtService.normalizeClientType(raw);
    }

    private static String resolveCurrentSessionId(HttpServletRequest request) {
        Object attr = request.getAttribute(KnowsAuthSessionFilter.ATTR_SESSION_ID);
        if (attr != null) {
            return String.valueOf(attr);
        }
        try {
            return SecurityUtils.getLoginUser().getToken();
        } catch (Exception e) {
            return null;
        }
    }

    private static String resolveCurrentClientType(HttpServletRequest request) {
        Object attr = request.getAttribute(KnowsAuthSessionFilter.ATTR_CLIENT_TYPE);
        return attr == null ? KnowsAuthSession.CLIENT_WEB : String.valueOf(attr);
    }

    private static String str(Map<String, Object> body, String key) {
        if (body == null) return null;
        Object val = body.get(key);
        return val == null ? null : String.valueOf(val);
    }
}
