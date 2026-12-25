package com.ruoyi.knows.support.l3;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import com.ruoyi.knows.support.factories.ChatRecordFactory;
import com.ruoyi.knows.support.factories.KnowledgeFactory;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.SessionFactory;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * L3 MockMvc：role4 只读访客仅可读公开知识与本人会话，所有写接口与无权限接口在 perms 层被拒且不产生数据变更。
 */
class VisitorReadOnlyIT extends AbstractIsolatedDbIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestUserFactory userFactory;

    @Autowired
    private KnowledgeFactory knowledgeFactory;

    @Autowired
    private SessionFactory sessionFactory;

    @Autowired
    private ChatRecordFactory chatRecordFactory;

    @Autowired
    private SecurityTestSupport security;

    @Test
    void visitorCanReadPublicKnowledgeAndOwnSessionList() throws Exception {
        LoginUser visitor = userFactory.createUser(4L);
        LoginUser owner = userFactory.createUser(5L);
        KnowsKnowledge publicKnowledge = knowledgeFactory.createPublic(
                owner.getUserId(), "IT-visitor-public", "public body");
        knowledgeFactory.createPrivate(owner.getUserId(), "IT-visitor-private", "private body");
        KnowsInterviewSession session = sessionFactory.createActive(visitor.getUserId());
        String token = security.createBearerToken(visitor);

        mockMvc.perform(get("/knows/knowledge/list").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].title").value("IT-visitor-public"));

        mockMvc.perform(get("/knows/knowledge/{id}", publicKnowledge.getKnowledgeId())
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("IT-visitor-public"));

        mockMvc.perform(get("/knows/session/list").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].sessionId").value(session.getSessionId()));
    }

    @Test
    void visitorWriteRequestsAreForbiddenAndLeaveDatabaseUnchanged() throws Exception {
        LoginUser visitor = userFactory.createUser(4L);
        LoginUser owner = userFactory.createUser(5L);
        KnowsKnowledge publicKnowledge = knowledgeFactory.createPublic(
                owner.getUserId(), "IT-visitor-readonly", "public body");
        KnowsInterviewSession visitorSession = sessionFactory.createActive(visitor.getUserId());
        chatRecordFactory.createRounds(visitorSession.getSessionId(), 1);
        String token = security.createBearerToken(visitor);

        expectForbidden(post("/knows/knowledge")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"IT-visitor-denied\",\"content\":\"denied\",\"isPublic\":\"1\"}"), token);
        expectForbidden(put("/knows/knowledge")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"knowledgeId\":" + publicKnowledge.getKnowledgeId()
                        + ",\"title\":\"hacked\",\"content\":\"hacked\"}"), token);
        expectForbidden(put("/knows/knowledge/changeStatus")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"knowledgeId\":" + publicKnowledge.getKnowledgeId() + ",\"status\":\"1\"}"), token);
        expectForbidden(delete("/knows/knowledge/{id}", publicKnowledge.getKnowledgeId()), token);
        expectForbidden(post("/knows/knowledge/reindexVector"), token);

        expectForbidden(post("/knows/session/create")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"careerId\":1,\"difficultyLevel\":3,\"interviewerId\":1}"), token);
        expectForbidden(post("/knows/session/end/{sessionId}", visitorSession.getSessionId()), token);

        expectForbidden(post("/knows/chat/send")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sessionId\":\"" + visitorSession.getSessionId()
                        + "\",\"content\":\"hello\"}"), token);
        expectForbidden(post("/knows/chat/clear")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sessionId\":\"" + visitorSession.getSessionId()
                        + "\",\"mode\":\"all\"}"), token);

        expectForbidden(get("/knows/resume/list"), token);
        expectForbidden(put("/knows/resume")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"resumeId\":1,\"resumeName\":\"hacked\"}"), token);

        // 所有写请求均在权限层被拒，数据库内容与种子完全一致
        assertThat(jdbc().queryForObject("SELECT COUNT(*) FROM knows_knowledge", Long.class))
                .isEqualTo(1L);
        assertThat(jdbc().queryForObject(
                "SELECT title FROM knows_knowledge WHERE knowledge_id = ?",
                String.class, publicKnowledge.getKnowledgeId())).isEqualTo("IT-visitor-readonly");
        assertThat(jdbc().queryForObject(
                "SELECT status FROM knows_knowledge WHERE knowledge_id = ?",
                String.class, publicKnowledge.getKnowledgeId())).isEqualTo("0");
        assertThat(jdbc().queryForObject("SELECT COUNT(*) FROM knows_interview_session", Long.class))
                .isEqualTo(1L);
        assertThat(jdbc().queryForObject(
                "SELECT status FROM knows_interview_session WHERE session_id = ?",
                String.class, visitorSession.getSessionId())).isEqualTo("0");
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_chat_record WHERE session_id = ?",
                Long.class, visitorSession.getSessionId())).isEqualTo(2L);
    }

    private void expectForbidden(MockHttpServletRequestBuilder builder, String token) throws Exception {
        mockMvc.perform(builder.header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
    }
}
