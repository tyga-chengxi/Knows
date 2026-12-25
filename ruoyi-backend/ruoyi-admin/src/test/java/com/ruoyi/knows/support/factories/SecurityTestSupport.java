package com.ruoyi.knows.support.factories;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.framework.web.service.TokenService;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 安全上下文测试辅助：
 * - L2 服务层用例：把 LoginUser 注入 SecurityContextHolder；
 * - L3 MockMvc 用例：走真实 TokenService 生成 JWT 并写入 Redis，配合 Authorization 头走完整鉴权链路。
 */
@Component
public class SecurityTestSupport {

    private final TokenService tokenService;

    public SecurityTestSupport(TokenService tokenService) {
        this.tokenService = tokenService;
    }

    /** 服务层用例：直接绑定登录态（无 JWT，适合调用 Service） */
    public void login(LoginUser loginUser) {
        UsernamePasswordAuthenticationToken authentication =
                new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    public void logout() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    /** L3 用例：走真实 TokenService 生成 Bearer JWT（同时写入 Redis login_tokens:） */
    public String createBearerToken(LoginUser loginUser) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("User-Agent", "JUnit-IT");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            String token = tokenService.createToken(loginUser);
            return "Bearer " + token;
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    public MockHttpServletRequestBuilder withBearer(MockHttpServletRequestBuilder builder, String bearerToken) {
        return builder.header("Authorization", bearerToken);
    }
}
