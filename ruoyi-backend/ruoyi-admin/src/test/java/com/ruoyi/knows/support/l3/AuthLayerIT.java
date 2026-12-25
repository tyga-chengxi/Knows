package com.ruoyi.knows.support.l3;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * L3 MockMvc：JWT 认证层 → perms 功能权限分层（401 与 403 口径）。
 */
class AuthLayerIT extends AbstractIsolatedDbIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestUserFactory userFactory;

    @Autowired
    private SecurityTestSupport security;

    @Test
    void requestWithoutTokenIsRejectedWith401Code() throws Exception {
        mockMvc.perform(get("/knows/session/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void requestWithInvalidTokenIsRejectedWith401Code() throws Exception {
        mockMvc.perform(get("/knows/session/list")
                        .header("Authorization", "Bearer invalid-token-for-it"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void authenticatedUserWithoutPermsGets403BeforeController() throws Exception {
        LoginUser seeker = userFactory.createUser(5L);
        String token = security.createBearerToken(seeker);

        // role5 普通求职用户不具备知识库列表权限
        mockMvc.perform(get("/knows/knowledge/list").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void authenticatedUserWithPermsPassesAndReachesController() throws Exception {
        LoginUser seeker = userFactory.createUser(5L);
        String token = security.createBearerToken(seeker);

        mockMvc.perform(get("/knows/session/list").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.total").value(0));
    }
}
