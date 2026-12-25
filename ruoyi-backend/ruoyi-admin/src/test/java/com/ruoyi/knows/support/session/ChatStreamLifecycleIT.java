package com.ruoyi.knows.support.session;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.common.QuotaRateLimiter;
import com.ruoyi.knows.common.QuotaReservation;
import com.ruoyi.knows.common.sse.SseStreamHandle;
import com.ruoyi.knows.common.sse.SseStreamRegistry;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.service.AiService;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.SessionFactory;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.redisson.api.RedissonClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * L2 独立隔离库：对话流生命周期（正常同事务落库、上游错误、取消释放上游、END 归还配额、Controller 校验）。
 */
class ChatStreamLifecycleIT extends AbstractIsolatedDbIT {

    private static final String LONG_ANSWER_INPUT =
            "我熟悉Java并发编程与JVM调优，了解AQS和线程池原理，也在项目中实践过缓存与消息队列。";

    @Autowired
    private AiService aiService;
    @Autowired
    private QuotaRateLimiter quotaRateLimiter;
    @Autowired
    private SseStreamRegistry streamRegistry;
    @Autowired
    private ChatModel chatModel;
    @Autowired
    private TestUserFactory userFactory;
    @Autowired
    private SessionFactory sessionFactory;
    @Autowired
    private SecurityTestSupport security;
    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private RedissonClient redissonClient;

    @BeforeEach
    void resetChatModel() {
        Mockito.reset(chatModel);
    }

    @Test
    void normalCompletionPersistsUserAndAiRowsTogetherAndStreamsStrippedDelta() {
        LoginUser user = userFactory.createUser(5L);
        KnowsInterviewSession session = sessionFactory.createActive(user.getUserId());
        QuotaReservation reservation = quotaRateLimiter.reserve(
                5L, user.getUserId(), QuotaRateLimiter.API_TYPE_AI);
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.just(
                response("这是回答正文"),
                response("【评分与建议】\n评分：8.0/10\n建议：补充锁升级细节")));

        CapturingEmitter emitter = new CapturingEmitter();
        SseStreamHandle handle = new SseStreamHandle(emitter);
        aiService.chatStream(session.getSessionId(), LONG_ANSWER_INPUT, handle, reservation);

        assertThat(handle.isTerminal()).isTrue();
        assertThat(handle.isCancelled()).isFalse();
        assertThat(emitter.isCompleted()).isTrue();
        assertThat(reservation.isReleased()).isFalse();
        assertThat(emitter.types()).containsExactly("intent", "delta", "done");
        String deltas = emitter.deltaContents();
        assertThat(deltas).isEqualTo("这是回答正文");
        assertThat(deltas).doesNotContain("评分与建议");
        Map<String, Object> done = emitter.single("done");
        long recordId = ((Number) done.get("recordId")).longValue();
        assertThat(recordId).isPositive();

        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_chat_record WHERE session_id = ?", Long.class,
                session.getSessionId())).isEqualTo(2L);
        Map<String, Object> userRow = jdbc().queryForMap(
                "SELECT record_id, sender, content, round_num FROM knows_chat_record "
                        + "WHERE session_id = ? AND sender = 'u'", session.getSessionId());
        Map<String, Object> aiRow = jdbc().queryForMap(
                "SELECT record_id, content, round_num, question_score, suggestion FROM knows_chat_record "
                        + "WHERE session_id = ? AND sender = 'a'", session.getSessionId());
        assertThat(((Number) userRow.get("round_num")).intValue())
                .isEqualTo(((Number) aiRow.get("round_num")).intValue());
        assertThat(userRow.get("content")).isEqualTo(LONG_ANSWER_INPUT);
        assertThat(aiRow.get("content")).isEqualTo("这是回答正文");
        assertThat(((Number) aiRow.get("record_id")).longValue()).isEqualTo(recordId);
        assertThat((BigDecimal) aiRow.get("question_score")).isEqualByComparingTo("8.0");
        assertThat(aiRow.get("suggestion")).isEqualTo("补充锁升级细节");
    }

    @Test
    void upstreamErrorEmitsReasonAndWritesNoRecords() {
        LoginUser user = userFactory.createUser(5L);
        KnowsInterviewSession session = sessionFactory.createActive(user.getUserId());
        QuotaReservation reservation = quotaRateLimiter.reserve(
                5L, user.getUserId(), QuotaRateLimiter.API_TYPE_AI);
        when(chatModel.stream(any(Prompt.class)))
                .thenReturn(Flux.error(new RuntimeException("upstream boom")));

        CapturingEmitter emitter = new CapturingEmitter();
        SseStreamHandle handle = new SseStreamHandle(emitter);
        aiService.chatStream(session.getSessionId(), LONG_ANSWER_INPUT, handle, reservation);

        assertThat(handle.isTerminal()).isTrue();
        assertThat(emitter.isCompleted()).isTrue();
        assertThat(emitter.types()).containsExactly("intent", "error");
        Map<String, Object> error = emitter.single("error");
        assertThat(error.get("reason")).isEqualTo("upstream_error");
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_chat_record WHERE session_id = ?", Long.class,
                session.getSessionId())).isZero();
    }

    @Test
    void abortDisposesFluxSubscriptionAndBlocksLatePersistence() {
        LoginUser user = userFactory.createUser(5L);
        KnowsInterviewSession session = sessionFactory.createActive(user.getUserId());
        QuotaReservation reservation = quotaRateLimiter.reserve(
                5L, user.getUserId(), QuotaRateLimiter.API_TYPE_AI);
        AtomicBoolean disposed = new AtomicBoolean(false);
        when(chatModel.stream(any(Prompt.class))).thenReturn(
                Flux.<ChatResponse>never().doOnCancel(() -> disposed.set(true)));

        CapturingEmitter emitter = new CapturingEmitter();
        SseStreamHandle handle = new SseStreamHandle(emitter);
        aiService.chatStream(session.getSessionId(), LONG_ANSWER_INPUT, handle, reservation);
        assertThat(handle.isTerminal()).isFalse();

        handle.abort();

        assertThat(handle.isCancelled()).isTrue();
        assertThat(disposed.get()).isTrue();
        assertThat(emitter.isCompleted()).isTrue();
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_chat_record WHERE session_id = ?", Long.class,
                session.getSessionId())).isZero();
    }

    @Test
    void alreadyTerminalHandleReleasesReservationWithoutCallingModel() {
        LoginUser user = userFactory.createUser(5L);
        KnowsInterviewSession session = sessionFactory.createActive(user.getUserId());
        QuotaReservation reservation = quotaRateLimiter.reserve(
                5L, user.getUserId(), QuotaRateLimiter.API_TYPE_AI);
        CapturingEmitter emitter = new CapturingEmitter();
        SseStreamHandle handle = new SseStreamHandle(emitter);
        handle.abort();

        aiService.chatStream(session.getSessionId(), LONG_ANSWER_INPUT, handle, reservation);

        assertThat(reservation.isReleased()).isTrue();
        assertThat(emitter.getEvents()).isEmpty();
        verify(chatModel, never()).stream(any(Prompt.class));
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_chat_record WHERE session_id = ?", Long.class,
                session.getSessionId())).isZero();
    }

    @Test
    void endIntentReleasesQuotaWritesNoRecordAndEndsSession() {
        LoginUser user = userFactory.createUser(5L);
        KnowsInterviewSession session = sessionFactory.createActive(user.getUserId());
        QuotaReservation reservation = quotaRateLimiter.reserve(
                5L, user.getUserId(), QuotaRateLimiter.API_TYPE_AI);
        String dayKey = "quota:" + QuotaRateLimiter.API_TYPE_AI + ":"
                + LocalDate.now().format(DateTimeFormatter.ofPattern("yyyyMMdd"))
                + ":5:" + user.getUserId();
        assertThat(redissonClient.getAtomicLong(dayKey).get()).isEqualTo(1L);

        CapturingEmitter emitter = new CapturingEmitter();
        SseStreamHandle handle = new SseStreamHandle(emitter);
        aiService.chatStream(session.getSessionId(), "结束面试", handle, reservation);

        verify(chatModel, never()).stream(any(Prompt.class));
        assertThat(reservation.isReleased()).isTrue();
        assertThat(redissonClient.getAtomicLong(dayKey).get()).isZero();
        assertThat(handle.isTerminal()).isTrue();
        assertThat(emitter.types()).containsExactly("intent", "done");
        Map<String, Object> done = emitter.single("done");
        assertThat(done.get("intent")).isEqualTo("END");
        assertThat(done.get("ended")).isEqualTo(true);
        assertThat(((Number) done.get("recordId")).longValue()).isZero();
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_chat_record WHERE session_id = ?", Long.class,
                session.getSessionId())).isZero();
        assertThat(jdbc().queryForObject(
                "SELECT status FROM knows_interview_session WHERE session_id = ?", String.class,
                session.getSessionId())).isEqualTo("1");
    }

    @Test
    void controllerRejectsInvalidInputWith400AndDuplicateStreamWith409() throws Exception {
        LoginUser user = userFactory.createUser(5L);
        KnowsInterviewSession session = sessionFactory.createActive(user.getUserId());
        String token = security.createBearerToken(user);
        String sid = session.getSessionId();

        mockMvc.perform(post("/knows/chat/send")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + sid + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
        mockMvc.perform(post("/knows/chat/send")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\" \",\"content\":\"hello\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
        mockMvc.perform(post("/knows/chat/send")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + sid + "\",\"content\":\""
                                + "a".repeat(4001) + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
        mockMvc.perform(post("/knows/chat/clear")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + sid + "\",\"mode\":\"unknown\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        mockMvc.perform(get("/knows/chat/history/{sessionId}", sid)
                        .header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value("0"));

        SseStreamRegistry.Lease lease = streamRegistry.tryAcquire(sid);
        try {
            mockMvc.perform(post("/knows/chat/send")
                            .header("Authorization", token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"sessionId\":\"" + sid + "\",\"content\":\"hello\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(409));
        } finally {
            lease.release();
        }
    }

    private static ChatResponse response(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    /** 捕获 SseStreamHandle 下发的事件，避免真实 Servlet 异步生命周期 */
    private static final class CapturingEmitter extends SseEmitter {
        private final List<Map<String, Object>> events = new CopyOnWriteArrayList<>();
        private final AtomicBoolean completed = new AtomicBoolean(false);

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            for (ResponseBodyEmitter.DataWithMediaType item : builder.build()) {
                Object data = item.getData();
                if (data instanceof Map<?, ?> map) {
                    Map<String, Object> copy = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> e : map.entrySet()) {
                        copy.put(String.valueOf(e.getKey()), e.getValue());
                    }
                    events.add(copy);
                }
            }
        }

        @Override
        public void complete() {
            completed.set(true);
        }

        boolean isCompleted() {
            return completed.get();
        }

        List<Map<String, Object>> getEvents() {
            return events;
        }

        List<String> types() {
            List<String> result = new ArrayList<>();
            for (Map<String, Object> event : events) {
                result.add(String.valueOf(event.get("type")));
            }
            return result;
        }

        String deltaContents() {
            StringBuilder sb = new StringBuilder();
            for (Map<String, Object> event : events) {
                if ("delta".equals(event.get("type"))) {
                    sb.append(event.get("content"));
                }
            }
            return sb.toString();
        }

        Map<String, Object> single(String type) {
            return events.stream()
                    .filter(e -> type.equals(e.get("type")))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("缺少 SSE 事件: " + type));
        }
    }
}
