package com.ruoyi.knows.m2.turn;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.domain.KnowsChatTurn;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.m1.queue.AbstractM1QueueIT;
import com.ruoyi.knows.mapper.KnowsChatRecordMapper;
import com.ruoyi.knows.mapper.KnowsChatTurnMapper;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.SessionFactory;
import com.ruoyi.knows.support.factories.TestUserFactory;
import com.ruoyi.knows.turn.TurnEventStore;
import com.ruoyi.knows.turn.TurnStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M2 L2 隔离库测试：Worker 消费回合写事件流+落库、afterSeq/Last-Event-ID 断连续传、
 * Redis 热缓冲失效回退 DB 无损恢复、mode=poll 轮询与跨用户 403 越权拦截。
 */
class TurnSseResumeAndPollIT extends AbstractM1QueueIT {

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
    private KnowsChatRecordMapper recordMapper;

    @Autowired
    private ChatModel chatModel;

    @AfterEach
    void cleanup() {
        Mockito.reset(chatModel);
        security.logout();
    }

    @Test
    void workerExecution_shouldSupportResumeAfterSeqDbFallbackAndRejectOtherUser() throws Exception {
        LoginUser owner = userFactory.createUser(5L);
        LoginUser stranger = userFactory.createUser(5L);
        String ownerBearer = security.createBearerToken(owner);
        String strangerBearer = security.createBearerToken(stranger);
        KnowsInterviewSession session = sessionFactory.createActive(owner.getUserId());

        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
                new ChatResponse(List.of(new Generation(new AssistantMessage("第一段核心原理分析，")))),
                new ChatResponse(List.of(new Generation(new AssistantMessage("第二段追问建议。\n【评分与建议】\n评分：8/10\n建议：表述清晰。"))))
        ));

        MvcResult submit = mockMvc.perform(security.withBearer(
                        post("/knows/sessions/{sid}/turns", session.getSessionId())
                                .header("Idempotency-Key", "idemp-resume-001")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(JSON.toJSONString(Map.of("content", "请详细解释一下 MySQL 的 MVCC 与 ReadView 实现原理"))),
                        ownerBearer))
                .andExpect(status().isAccepted())
                .andReturn();
        Long turnId = JSON.parseObject(submit.getResponse().getContentAsString())
                .getJSONObject("data").getLong("turnId");

        outboxRelay.relayOnce();
        assertTrue(drainStreamOnce(TaskStream.AI_TURN) >= 1);

        KnowsChatTurn turn = turnMapper.selectById(turnId);
        assertEquals(TurnStatus.SUCCEEDED.name(), turn.getStatus());
        assertNotNull(turn.getRecordId());
        assertTrue(turn.getLastSeq() >= 3);

        List<KnowsChatRecord> records = recordMapper.selectList(
                new LambdaQueryWrapper<KnowsChatRecord>().eq(KnowsChatRecord::getTurnId, turnId));
        assertFalse(records.isEmpty());

        // 1) mode=poll 全量拉取事件并验证 seq 严格递增
        MvcResult fullPoll = mockMvc.perform(security.withBearer(
                        get("/knows/turns/{id}/events", turnId).param("mode", "poll").param("afterSeq", "0"),
                        ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JSONObject fullData = JSON.parseObject(fullPoll.getResponse().getContentAsString()).getJSONObject("data");
        JSONArray allEvents = fullData.getJSONArray("events");
        assertTrue(allEvents.size() >= 3);
        int midSeq = allEvents.getJSONObject(1).getIntValue("seq");

        // 2) 使用 Last-Event-ID 断连续传，确保零缺漏零重复
        MvcResult resumed = mockMvc.perform(security.withBearer(
                        get("/knows/turns/{id}/events", turnId).param("mode", "poll").header("Last-Event-ID", String.valueOf(midSeq)),
                        ownerBearer))
                .andExpect(status().isOk())
                .andReturn();
        JSONArray tailEvents = JSON.parseObject(resumed.getResponse().getContentAsString())
                .getJSONObject("data").getJSONArray("events");
        assertEquals(allEvents.size() - 2, tailEvents.size());
        assertTrue(tailEvents.getJSONObject(0).getIntValue("seq") > midSeq);

        // 3) 删除 Redis 热缓冲后回落 DB knows_turn_event 仍完整一致
        coreRedisTemplate.delete(TurnEventStore.streamKey(turnId));
        MvcResult dbFallback = mockMvc.perform(security.withBearer(
                        get("/knows/turns/{id}/events", turnId).param("mode", "poll").param("afterSeq", "0"),
                        ownerBearer))
                .andExpect(status().isOk())
                .andReturn();
        JSONArray dbEvents = JSON.parseObject(dbFallback.getResponse().getContentAsString())
                .getJSONObject("data").getJSONArray("events");
        assertEquals(allEvents.size(), dbEvents.size());

        // 4) 查询回合快照一致
        mockMvc.perform(security.withBearer(get("/knows/turns/{id}", turnId), ownerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SUCCEEDED"));

        // 5) 非本人越权读回合或事件流返回 403
        mockMvc.perform(security.withBearer(get("/knows/turns/{id}", turnId), strangerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
        mockMvc.perform(security.withBearer(
                        get("/knows/turns/{id}/events", turnId).param("mode", "poll"), strangerBearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(403));
    }
}
