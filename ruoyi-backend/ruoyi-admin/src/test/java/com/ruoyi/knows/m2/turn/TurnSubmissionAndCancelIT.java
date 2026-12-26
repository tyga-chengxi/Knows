package com.ruoyi.knows.m2.turn;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.domain.KnowsChatTurn;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.domain.KnowsTask;
import com.ruoyi.knows.domain.KnowsTaskOutbox;
import com.ruoyi.knows.m1.queue.AbstractM1QueueIT;
import com.ruoyi.knows.mapper.KnowsChatTurnMapper;
import com.ruoyi.knows.mapper.KnowsInterviewSessionMapper;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.SessionFactory;
import com.ruoyi.knows.support.factories.TestUserFactory;
import com.ruoyi.knows.turn.TurnStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M2 L2 隔离库测试：回合提交 202（同事务 turn+task+outbox）、幂等去重、并发 409、END 零模型调用与取消回合。
 */
class TurnSubmissionAndCancelIT extends AbstractM1QueueIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestUserFactory userFactory;

    @Autowired
    private SessionFactory sessionFactory;

    @Autowired
    private SecurityTestSupport security;

    @Autowired
    private KnowsChatTurnMapper turnMapper;

    @Autowired
    private KnowsInterviewSessionMapper sessionMapper;

    @Autowired
    private ChatModel chatModel;

    @AfterEach
    void cleanup() {
        Mockito.reset(chatModel);
        security.logout();
    }

    @Test
    void submitTurn_shouldBeIdempotentAndRejectConcurrentConflict409() throws Exception {
        LoginUser user = userFactory.createUser(5L);
        String bearer = security.createBearerToken(user);
        KnowsInterviewSession session = sessionFactory.createActive(user.getUserId());

        String body = JSON.toJSONString(Map.of("content", "请讲解一下 HashMap 在 JDK17 中的扩容机制"));
        MvcResult first = mockMvc.perform(security.withBearer(
                        post("/knows/sessions/{sid}/turns", session.getSessionId())
                                .header("Idempotency-Key", "idemp-turn-001")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body), bearer))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();

        Long turnId = JSON.parseObject(first.getResponse().getContentAsString())
                .getJSONObject("data").getLong("turnId");
        assertNotNull(turnId);

        KnowsChatTurn turn = turnMapper.selectById(turnId);
        assertEquals(TurnStatus.QUEUED.name(), turn.getStatus());

        KnowsTask task = taskMapper.selectOne(new LambdaQueryWrapper<KnowsTask>()
                .eq(KnowsTask::getBizId, String.valueOf(turnId))
                .last("LIMIT 1"));
        assertNotNull(task);
        assertEquals(TaskStream.AI_TURN.streamKey(), task.getStreamKey());
        long outboxCount = outboxMapper.selectCount(
                new LambdaQueryWrapper<KnowsTaskOutbox>().eq(KnowsTaskOutbox::getTaskId, task.getTaskId()));
        assertEquals(1L, outboxCount);

        // 同 Idempotency-Key 重复提交返回同一个 turnId，不重复建任务
        MvcResult duplicate = mockMvc.perform(security.withBearer(
                        post("/knows/sessions/{sid}/turns", session.getSessionId())
                                .header("Idempotency-Key", "idemp-turn-001")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body), bearer))
                .andExpect(status().isAccepted())
                .andReturn();
        Long dupTurnId = JSON.parseObject(duplicate.getResponse().getContentAsString())
                .getJSONObject("data").getLong("turnId");
        assertEquals(turnId, dupTurnId);

        // 同会话并发提交第二个新回合返回 409 冲突
        mockMvc.perform(security.withBearer(
                        post("/knows/sessions/{sid}/turns", session.getSessionId())
                                .header("Idempotency-Key", "idemp-turn-002")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body), bearer))
                .andExpect(status().isConflict());
    }

    @Test
    void endIntentTurn_shouldEndSessionWithZeroModelCalls() throws Exception {
        LoginUser user = userFactory.createUser(5L);
        String bearer = security.createBearerToken(user);
        KnowsInterviewSession session = sessionFactory.createActive(user.getUserId());

        MvcResult res = mockMvc.perform(security.withBearer(
                        post("/knows/sessions/{sid}/turns", session.getSessionId())
                                .header("Idempotency-Key", "idemp-end-001")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(JSON.toJSONString(Map.of("content", "结束面试"))), bearer))
                .andExpect(status().isAccepted())
                .andReturn();
        Long turnId = JSON.parseObject(res.getResponse().getContentAsString())
                .getJSONObject("data").getLong("turnId");

        outboxRelay.relayOnce();
        int drained = drainStreamOnce(TaskStream.AI_TURN);
        assertTrue(drained >= 1);

        KnowsChatTurn finished = turnMapper.selectById(turnId);
        assertEquals(TurnStatus.SUCCEEDED.name(), finished.getStatus());
        assertEquals("END", finished.getIntent());
        KnowsInterviewSession updatedSession = sessionMapper.selectById(session.getSessionId());
        assertEquals("1", updatedSession.getStatus());
        verify(chatModel, never()).stream(any(org.springframework.ai.chat.prompt.Prompt.class));
        verify(chatModel, never()).call(any(org.springframework.ai.chat.prompt.Prompt.class));
    }

    @Test
    void cancelTurn_shouldCancelQueuedTurnImmediatelyAndMarkRunningCancelRequested() throws Exception {
        LoginUser user = userFactory.createUser(5L);
        String bearer = security.createBearerToken(user);
        KnowsInterviewSession session = sessionFactory.createActive(user.getUserId());

        MvcResult submitRes = mockMvc.perform(security.withBearer(
                        post("/knows/sessions/{sid}/turns", session.getSessionId())
                                .header("Idempotency-Key", "idemp-cancel-queued")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(JSON.toJSONString(Map.of("content", "介绍一下 TCP 三次握手"))), bearer))
                .andExpect(status().isAccepted())
                .andReturn();
        Long turnId = JSON.parseObject(submitRes.getResponse().getContentAsString())
                .getJSONObject("data").getLong("turnId");

        mockMvc.perform(security.withBearer(post("/knows/turns/{id}/cancel", turnId), bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        KnowsChatTurn cancelled = turnMapper.selectById(turnId);
        assertEquals(TurnStatus.CANCELLED.name(), cancelled.getStatus());
        assertEquals(1, cancelled.getCancelRequested());

        // 再提交一个新回合模拟 RUNNING 态取消标记
        MvcResult secondRes = mockMvc.perform(security.withBearer(
                        post("/knows/sessions/{sid}/turns", session.getSessionId())
                                .header("Idempotency-Key", "idemp-cancel-running")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(JSON.toJSONString(Map.of("content", "介绍一下 HTTPS 握手"))), bearer))
                .andExpect(status().isAccepted())
                .andReturn();
        Long runningTurnId = JSON.parseObject(secondRes.getResponse().getContentAsString())
                .getJSONObject("data").getLong("turnId");
        turnMapper.markRunning(runningTurnId, new java.util.Date());

        MvcResult cancelRunning = mockMvc.perform(security.withBearer(
                        post("/knows/turns/{id}/cancel", runningTurnId), bearer))
                .andExpect(status().isOk())
                .andReturn();
        JSONObject data = JSON.parseObject(cancelRunning.getResponse().getContentAsString()).getJSONObject("data");
        assertNotNull(data);
        KnowsChatTurn marked = turnMapper.selectById(runningTurnId);
        assertEquals(1, marked.getCancelRequested());
    }
}
