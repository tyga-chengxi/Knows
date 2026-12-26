package com.ruoyi.knows.auth;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.framework.web.service.SysPermissionService;
import com.ruoyi.knows.common.logging.TraceIds;
import com.ruoyi.knows.config.KnowsAuthConfig;
import com.ruoyi.knows.contract.ApiErrorResponse;
import com.ruoyi.knows.contract.KnowsBizException;
import com.ruoyi.knows.contract.KnowsErrorCode;
import com.ruoyi.system.mapper.SysUserMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * M3 多端会话鉴权过滤器（位于 {@code JwtAuthenticationTokenFilter} 之前）：
 * <ul>
 *   <li>识别含 {@code sid} 声明的新版 Access JWT → 校验受众隔离（{@code knows-c} 禁入后台返 403）
 *       → 校验 {@code knows_auth_session} 未撤销（返 401） → 装配 {@link LoginUser}；</li>
 *   <li>无 {@code sid} 声明的旧版 RuoYi JWT 在兼容窗口内直接透传给旧 {@code JwtAuthenticationTokenFilter}，
 *       保障既有管理后台与全量 L2/L3 测试零破坏。</li>
 * </ul>
 */
@Component("knowsAuthSessionFilter")
public class KnowsAuthSessionFilter extends OncePerRequestFilter {

    public static final String ATTR_SESSION_ID = "KNOWS_AUTH_SESSION_ID";
    public static final String ATTR_CLIENT_TYPE = "KNOWS_AUTH_CLIENT_TYPE";
    public static final String ATTR_AUDIENCE = "KNOWS_AUTH_AUDIENCE";

    private final KnowsJwtService jwtService;
    private final KnowsAuthSessionService sessionService;
    private final KnowsAuthConfig authConfig;
    private final SysUserMapper userMapper;
    private final SysPermissionService permissionService;

    public KnowsAuthSessionFilter(KnowsJwtService jwtService,
                                  KnowsAuthSessionService sessionService,
                                  KnowsAuthConfig authConfig,
                                  SysUserMapper userMapper,
                                  SysPermissionService permissionService) {
        this.jwtService = jwtService;
        this.sessionService = sessionService;
        this.authConfig = authConfig;
        this.userMapper = userMapper;
        this.permissionService = permissionService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        if (SecurityUtils.getAuthentication() != null) {
            chain.doFilter(request, response);
            return;
        }
        String bearer = extractBearer(request);
        if (bearer == null || bearer.isBlank()) {
            chain.doFilter(request, response);
            return;
        }

        KnowsJwtService.AccessClaims claims;
        try {
            claims = jwtService.parseIfV2Token(bearer);
        } catch (KnowsBizException e) {
            writeError(response, e.getErrorCode(), e.getMessage());
            return;
        }

        // 旧版 RuoYi JWT（无 sid 声明）：兼容窗口内透传给旧过滤器
        if (claims == null) {
            if (authConfig == null || authConfig.isLegacyTokenEnabled()) {
                chain.doFilter(request, response);
            } else {
                writeError(response, KnowsErrorCode.AUTH_REQUIRED, null);
            }
            return;
        }

        // 受众隔离校验：C 端/小程序令牌禁止访问管理后台路径
        if (!KnowsJwtService.isAudienceAllowedForPath(claims.audience(), request.getRequestURI())) {
            writeError(response, KnowsErrorCode.AUTH_AUDIENCE_MISMATCH, null);
            return;
        }

        // 服务端会话实时撤销校验（Redis 撤销键/短缓存 + DB 回源）
        try {
            sessionService.verifySessionActive(claims);
        } catch (KnowsBizException e) {
            writeError(response, e.getErrorCode(), e.getMessage());
            return;
        }

        SysUser user = userMapper.selectUserById(claims.userId());
        if (user == null || !"0".equals(user.getStatus()) || "2".equals(user.getDelFlag())) {
            writeError(response, KnowsErrorCode.AUTH_SESSION_REVOKED, null);
            return;
        }

        Set<String> perms = permissionService.getMenuPermission(user);
        LoginUser loginUser = new LoginUser(user.getUserId(), user.getDeptId(), user, perms);
        loginUser.setToken(claims.sessionId());

        UsernamePasswordAuthenticationToken auth =
                new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities());
        auth.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(auth);

        request.setAttribute(ATTR_SESSION_ID, claims.sessionId());
        request.setAttribute(ATTR_CLIENT_TYPE, claims.clientType());
        request.setAttribute(ATTR_AUDIENCE, claims.audience());
        chain.doFilter(request, response);
    }

    private static String extractBearer(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || header.isBlank()) {
            return null;
        }
        String trimmed = header.trim();
        if (trimmed.length() > 7 && trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return trimmed.substring(7).trim();
        }
        return null;
    }

    private static void writeError(HttpServletResponse response, KnowsErrorCode code, String msg) throws IOException {
        String traceId = TraceIds.current() == null ? "" : TraceIds.current();
        ApiErrorResponse body = ApiErrorResponse.of(code, msg, null, traceId);
        response.setStatus(code.httpStatus());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(JSON.toJSONString(body));
    }
}
