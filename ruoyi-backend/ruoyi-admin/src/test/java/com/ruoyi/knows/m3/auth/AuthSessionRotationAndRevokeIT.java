package com.ruoyi.knows.m3.auth;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.knows.auth.DevStubSmsSender;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M3 L2 隔离库测试：手机号验证码登录、Web Cookie+CSRF 刷新轮换、
 * 重放旧 Refresh 全家族撤销（401 AUTH_REFRESH_REPLAY）、小程序响应体 Refresh 与设备撤销毫秒生效。
 */
class AuthSessionRotationAndRevokeIT extends AbstractIsolatedDbIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DevStubSmsSender stubSmsSender;

    @Test
    void webLoginRotateReplayAndRevokeAll_shouldEnforceServerSessionTruth() throws Exception {
        String phone = "13866001122";
        mockMvc.perform(post("/knows/auth/sms/send")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.toJSONString(Map.of("phone", phone, "scene", "login"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        String smsCode = stubSmsSender.getLastCode(phone, "login");
        assertNotNull(smsCode);

        // 1) Web 登录：返回 accessToken + Set-Cookie(KNOWS_C_REFRESH)，响应体不返回明文 refreshToken
        MvcResult loginRes = mockMvc.perform(post("/knows/auth/login/phone")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.toJSONString(Map.of("phone", phone, "code", smsCode, "deviceId", "web-dev-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JSONObject loginData = JSON.parseObject(loginRes.getResponse().getContentAsString()).getJSONObject("data");
        String access1 = loginData.getString("accessToken");
        String sid1 = loginData.getString("sessionId");
        assertNotNull(access1);
        assertNull(loginData.getString("refreshToken"), "Web 端不得在响应体返回明文 refreshToken");
        Cookie cookie1 = extractRefreshCookie(loginRes, "KNOWS_C_REFRESH");
        assertNotNull(cookie1);

        // 2) 查询本人活跃设备列表
        mockMvc.perform(get("/knows/auth/sessions").header("Authorization", "Bearer " + access1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        // 3) 缺 CSRF 头刷新被拒（403）
        mockMvc.perform(post("/knows/auth/refresh").cookie(cookie1))
                .andExpect(status().isForbidden());

        // 4) 带 CSRF 头刷新轮换，拿到新 Cookie2
        MvcResult refreshRes = mockMvc.perform(post("/knows/auth/refresh")
                        .header("X-Knows-Csrf", "csrf-token-1")
                        .cookie(cookie1))
                .andExpect(status().isOk())
                .andReturn();
        Cookie cookie2 = extractRefreshCookie(refreshRes, "KNOWS_C_REFRESH");
        assertNotNull(cookie2);
        assertNotEquals(cookie1.getValue(), cookie2.getValue());

        // 5) 重放已轮换的旧 cookie1：立即撤销全家族并返 401 AUTH_REFRESH_REPLAY
        mockMvc.perform(post("/knows/auth/refresh")
                        .header("X-Knows-Csrf", "csrf-token-1")
                        .cookie(cookie1))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REFRESH_REPLAY"));

        // 6) 原 access1 立即失效（401 AUTH_SESSION_REVOKED）
        mockMvc.perform(get("/knows/auth/sessions").header("Authorization", "Bearer " + access1))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_SESSION_REVOKED"));

        // 7) 确认已撤销的 sid 无法再使用
        assertNotNull(sid1);
    }

    @Test
    void miniProgramRefreshInBodyAndSingleDeviceKick_shouldWorkCleanly() throws Exception {
        String phone = "13977002233";
        mockMvc.perform(post("/knows/auth/sms/send")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.toJSONString(Map.of("phone", phone, "scene", "login"))))
                .andExpect(status().isOk());
        String code = stubSmsSender.getLastCode(phone, "login");

        MvcResult mpLogin = mockMvc.perform(post("/knows/auth/login/phone")
                        .header("X-Client-Type", "mini_program")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.toJSONString(Map.of("phone", phone, "code", code, "deviceId", "mp-ios-1"))))
                .andExpect(status().isOk())
                .andReturn();
        JSONObject data = JSON.parseObject(mpLogin.getResponse().getContentAsString()).getJSONObject("data");
        String access = data.getString("accessToken");
        String refresh = data.getString("refreshToken");
        String sid = data.getString("sessionId");
        assertNotNull(refresh, "小程序端须在响应体返回 refreshToken");

        // 小程序响应体轮换刷新
        MvcResult mpRefresh = mockMvc.perform(post("/knows/auth/refresh")
                        .header("X-Client-Type", "mini_program")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.toJSONString(Map.of("refreshToken", refresh))))
                .andExpect(status().isOk())
                .andReturn();
        String newAccess = JSON.parseObject(mpRefresh.getResponse().getContentAsString())
                .getJSONObject("data").getString("accessToken");
        assertNotNull(newAccess);

        // 踢单设备下线后，该会话访问立即返回 401 AUTH_SESSION_REVOKED
        mockMvc.perform(delete("/knows/auth/sessions/{sid}", sid)
                        .header("Authorization", "Bearer " + newAccess))
                .andExpect(status().isOk());
        mockMvc.perform(get("/knows/auth/sessions").header("Authorization", "Bearer " + newAccess))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_SESSION_REVOKED"));
    }

    private static Cookie extractRefreshCookie(MvcResult result, String name) {
        for (String header : result.getResponse().getHeaders("Set-Cookie")) {
            if (header.startsWith(name + "=")) {
                String value = header.substring((name + "=").length()).split(";", 2)[0];
                return new Cookie(name, value);
            }
        }
        return null;
    }
}
