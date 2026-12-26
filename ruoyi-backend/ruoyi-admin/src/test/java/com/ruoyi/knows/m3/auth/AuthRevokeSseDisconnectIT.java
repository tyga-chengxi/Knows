package com.ruoyi.knows.m3.auth;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.auth.KnowsAuthSessionService;
import com.ruoyi.knows.domain.KnowsAuthSession;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.m1.queue.AbstractM1QueueIT;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.SessionFactory;
import com.ruoyi.knows.support.factories.TestUserFactory;
import com.ruoyi.knows.turn.TurnService;
import com.ruoyi.knows.turn.TurnSubmitResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M3 L2 隔离库测试：活跃回合 SSE 订阅期间触发全部下线撤销，
 * 验证 KnowsAuthRevocationBus 广播后 TurnService 立即关闭对应 SseEmitter。
 */
class AuthRevokeSseDisconnectIT extends AbstractM1QueueIT {

    @Autowired
    private TurnService turnService;

    @Autowired
    private KnowsAuthSessionService authSessionService;

    @Autowired
    private TestUserFactory userFactory;

    @Autowired
    private SessionFactory sessionFactory;

    @Autowired
    private SecurityTestSupport security;

    @AfterEach
    void cleanup() {
        security.logout();
    }

    @Test
    void revokeAllSessions_shouldImmediatelyCloseActiveTurnSseSubscription() throws Exception {
        LoginUser user = userFactory.createUser(5L);
        KnowsAuthSessionService.IssuedSession authSession = authSessionService.issueSession(
                user.getUserId(), KnowsAuthSession.CLIENT_WEB, "sse-tab-1", "127.0.0.1", "JUnit");
        user.setToken(authSession.sessionId());
        security.login(user);

        KnowsInterviewSession interviewSession = sessionFactory.createActive(user.getUserId());
        TurnSubmitResult submitted = turnService.submitTurn(
                interviewSession.getSessionId(), "请讲解 Redis 跳表结构", "idemp-sse-revoke-1", null);

        SseEmitter emitter = turnService.subscribeSse(submitted.turnId(), 0);
        assertNotNull(emitter);

        CountDownLatch completedLatch = new CountDownLatch(1);
        AtomicBoolean completed = new AtomicBoolean(false);
        emitter.onCompletion(() -> {
            completed.set(true);
            completedLatch.countDown();
        });

        // 触发全部下线：通过 KnowsAuthRevocationBus 广播即时关闭该用户的在途 SSE 订阅
        authSessionService.revokeAllSessions(user.getUserId(), "revoke_all");

        assertTrue(completedLatch.await(5, TimeUnit.SECONDS), "撤销会话后活跃 SSE 应在 5 秒内被服务端主动关闭");
        assertTrue(completed.get());
    }
}
