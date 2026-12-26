package com.ruoyi.knows.m3.auth;

import com.alibaba.fastjson2.JSON;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.auth.KnowsAuthSessionService;
import com.ruoyi.knows.domain.KnowsAuthSession;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M3 L2 隔离库测试：跨端受众隔离（knows-c 禁入后台返 403 AUTH_AUDIENCE_MISMATCH）、
 * 微信外部身份唯一绑定防冲突与旧 RuoYi JWT 过渡兼容窗口。
 */
class AuthAudienceAndLegacyCompatIT extends AbstractIsolatedDbIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KnowsAuthSessionService sessionService;

    @Autowired
    private TestUserFactory userFactory;

    @Autowired
    private SecurityTestSupport security;

    @Test
    void consumerTokenAccessingAdminPaths_shouldReturn403AudienceMismatchWhileAdminPasses() throws Exception {
        LoginUser role3 = userFactory.createUser(3L);

        // 即使账号拥有 role 3 权限，若签发的是 C 端受众 (knows-c)，访问后台专属接口也必须被受众隔离拒绝
        KnowsAuthSessionService.IssuedSession webSession = sessionService.issueSession(
                role3.getUserId(), KnowsAuthSession.CLIENT_WEB, "c-browser", "127.0.0.1", "JUnit");

        mockMvc.perform(get("/knows/ai/usage/summary")
                        .header("Authorization", "Bearer " + webSession.accessToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_AUDIENCE_MISMATCH"));

        mockMvc.perform(post("/knows/knowledge/reconcile")
                        .header("Authorization", "Bearer " + webSession.accessToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("AUTH_AUDIENCE_MISMATCH"));

        // 签发管理端受众 (knows-admin) 后同一 role 3 账号正常访问
        KnowsAuthSessionService.IssuedSession adminSession = sessionService.issueSession(
                role3.getUserId(), KnowsAuthSession.CLIENT_ADMIN, "admin-browser", "127.0.0.1", "JUnit");

        mockMvc.perform(get("/knows/ai/usage/summary")
                        .header("Authorization", "Bearer " + adminSession.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    void weChatBindAndLegacyRuoYiJwt_shouldCoexistDuringTransitionWindow() throws Exception {
        // 1) 未绑定微信 code 首次登录返回 bindRequired=true
        mockMvc.perform(post("/knows/auth/wx/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.toJSONString(Map.of("code", "wx-code-unique-001"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bindRequired").value(true));

        // 2) 带 phoneCode 服务端换号并绑定成功
        mockMvc.perform(post("/knows/auth/wx/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.toJSONString(Map.of(
                                "code", "wx-code-unique-001",
                                "phoneCode", "13899001122",
                                "deviceId", "mp-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bindRequired").value(false))
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.data.refreshToken").isNotEmpty());

        // 3) 旧版 RuoYi JWT 在兼容窗口内继续正常访问（无 sid 透传 JwtAuthenticationTokenFilter）
        LoginUser legacyRole3 = userFactory.createUser(3L);
        String legacyBearer = security.createBearerToken(legacyRole3);
        mockMvc.perform(security.withBearer(get("/knows/ai/usage/summary"), legacyBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }
}
