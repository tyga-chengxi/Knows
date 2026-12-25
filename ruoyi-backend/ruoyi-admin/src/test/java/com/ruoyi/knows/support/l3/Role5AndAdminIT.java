package com.ruoyi.knows.support.l3;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.domain.KnowsResume;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import com.ruoyi.knows.support.factories.KnowledgeFactory;
import com.ruoyi.knows.support.factories.ResumeFactory;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.SessionFactory;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * L3 MockMvc：role5 普通求职用户的权限边界与数据隔离，以及 admin 的 *:*:* 直通与简历归属硬约束。
 */
class Role5AndAdminIT extends AbstractIsolatedDbIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestUserFactory userFactory;

    @Autowired
    private SessionFactory sessionFactory;

    @Autowired
    private ResumeFactory resumeFactory;

    @Autowired
    private KnowledgeFactory knowledgeFactory;

    @Autowired
    private SecurityTestSupport security;

    @Test
    void seekerOnlySeesOwnDataAndCannotManageKnowledge() throws Exception {
        LoginUser seeker = userFactory.createUser(5L);
        LoginUser other = userFactory.createUser(5L);
        KnowsInterviewSession ownSession = sessionFactory.createActive(seeker.getUserId());
        KnowsInterviewSession otherSession = sessionFactory.createActive(other.getUserId());
        KnowsResume ownResume = resumeFactory.createResume(seeker.getUserId());
        KnowsResume otherResume = resumeFactory.createResume(other.getUserId());
        String token = security.createBearerToken(seeker);

        mockMvc.perform(get("/knows/session/list").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].sessionId").value(ownSession.getSessionId()));

        mockMvc.perform(get("/knows/resume/list").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].resumeName").value(ownResume.getResumeName()));

        // 知识库管理未授权：列表/详情/新增全部被 perms 层拦截
        mockMvc.perform(get("/knows/knowledge/list").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        mockMvc.perform(get("/knows/knowledge/{id}", 1L).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        mockMvc.perform(post("/knows/knowledge")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"IT-seeker-denied\",\"content\":\"denied\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        assertThat(jdbc().queryForObject("SELECT COUNT(*) FROM knows_knowledge", Long.class)).isZero();

        // 有 perms 但越权访问他人资源：进入业务层后被归属校验拦截（无 code 的 ServiceException）
        mockMvc.perform(get("/knows/session/review/{sessionId}", otherSession.getSessionId())
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500));
        mockMvc.perform(post("/knows/session/end/{sessionId}", otherSession.getSessionId())
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500));
        mockMvc.perform(get("/knows/chat/history/{sessionId}", otherSession.getSessionId())
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500));
        mockMvc.perform(get("/knows/resume/detail/{resumeId}", otherResume.getResumeId())
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500));
        mockMvc.perform(delete("/knows/resume/{resumeId}", otherResume.getResumeId())
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500));

        // 越权操作后他人会话与简历保持原状态
        assertThat(jdbc().queryForObject(
                "SELECT status FROM knows_interview_session WHERE session_id = ?",
                String.class, otherSession.getSessionId())).isEqualTo("0");
        assertThat(jdbc().queryForObject(
                "SELECT del_flag FROM knows_resume WHERE resume_id = ?",
                String.class, otherResume.getResumeId())).isEqualTo("0");
    }

    @Test
    void adminPassesPermsButResumeOwnershipStillEnforced() throws Exception {
        LoginUser userA = userFactory.createUser(5L);
        LoginUser userB = userFactory.createUser(5L);
        KnowsInterviewSession sessionA = sessionFactory.createActive(userA.getUserId());
        KnowsInterviewSession sessionB = sessionFactory.createEnded(userB.getUserId());
        KnowsResume resumeB = resumeFactory.createResume(userB.getUserId());
        KnowsKnowledge privateKnowledge = knowledgeFactory.createPrivate(
                userB.getUserId(), "IT-admin-visible", "private body");
        LoginUser admin = userFactory.loadLoginUser(1L);
        String token = security.createBearerToken(admin);

        mockMvc.perform(get("/knows/knowledge/list").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].title").value("IT-admin-visible"));

        mockMvc.perform(get("/knows/knowledge/{id}", privateKnowledge.getKnowledgeId())
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("IT-admin-visible"));

        mockMvc.perform(post("/knows/knowledge")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"IT-admin-knowledge\",\"content\":\"admin body\",\"isPublic\":\"1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        assertThat(jdbc().queryForObject(
                "SELECT user_id FROM knows_knowledge WHERE title = 'IT-admin-knowledge'", Long.class))
                .isEqualTo(1L);

        // admin 数据范围为 A，可看全会话列表
        mockMvc.perform(get("/knows/session/list").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.rows[*].sessionId",
                        containsInAnyOrder(sessionA.getSessionId(), sessionB.getSessionId())));

        // 简历归属硬约束：即使 admin 拥有 *:*:* 也不可越权读取他人简历
        mockMvc.perform(get("/knows/resume/detail/{resumeId}", resumeB.getResumeId())
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(500));
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_resume WHERE resume_id = ? AND del_flag = '0'",
                Long.class, resumeB.getResumeId())).isEqualTo(1L);
    }
}
