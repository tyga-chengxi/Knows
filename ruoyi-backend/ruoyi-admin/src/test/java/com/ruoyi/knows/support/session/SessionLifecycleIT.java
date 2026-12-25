package com.ruoyi.knows.support.session;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.domain.vo.KnowsSessionVo;
import com.ruoyi.knows.service.IKnowsChatService;
import com.ruoyi.knows.service.IKnowsSessionService;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import com.ruoyi.knows.support.factories.ChatRecordFactory;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.SessionFactory;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L2 独立隔离库：会话 CAS、归档只读、清空上下文模式与行级数据范围。
 */
class SessionLifecycleIT extends AbstractIsolatedDbIT {

    @Autowired
    private IKnowsSessionService sessionService;
    @Autowired
    private IKnowsChatService chatService;
    @Autowired
    private TestUserFactory userFactory;
    @Autowired
    private SessionFactory sessionFactory;
    @Autowired
    private ChatRecordFactory chatRecordFactory;
    @Autowired
    private SecurityTestSupport security;

    @Test
    void endSessionUsesCasAndKeepsArchivedReadOnly() {
        LoginUser owner = userFactory.createUser(5L);
        KnowsInterviewSession active = sessionFactory.createActive(owner.getUserId());
        KnowsInterviewSession archived = sessionFactory.createArchived(owner.getUserId());
        chatRecordFactory.createRounds(archived.getSessionId(), 1);

        security.login(owner);
        // 系统结束走 CAS：只有第一次 0 -> 1 成功
        assertThat(sessionService.endSessionBySystem(active.getSessionId())).isTrue();
        assertThat(sessionService.endSessionBySystem(active.getSessionId())).isFalse();
        assertThat(sessionService.getSession(active.getSessionId()).getStatus()).isEqualTo("1");
        assertThatThrownBy(() -> sessionService.endSession(active.getSessionId()))
                .isInstanceOf(ServiceException.class);

        // 归档会话只读：可读复盘，但校验活跃失败、结束/清空均不可执行
        assertThat(sessionService.getReviewDetail(archived.getSessionId()).getSessionId())
                .isEqualTo(archived.getSessionId());
        assertThatThrownBy(() -> sessionService.validateActive(archived.getSessionId()))
                .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> sessionService.endSession(archived.getSessionId()))
                .isInstanceOf(ServiceException.class);
        assertThat(sessionService.endSessionBySystem(archived.getSessionId())).isFalse();
        assertThat(sessionService.getSession(archived.getSessionId()).getStatus()).isEqualTo("2");
        assertThat(chatService.getHistory(archived.getSessionId())).hasSize(2);
    }

    @Test
    void endSessionNormalPathTransitionsOnce() {
        LoginUser owner = userFactory.createUser(5L);
        KnowsInterviewSession session = sessionFactory.createActive(owner.getUserId());
        security.login(owner);

        sessionService.endSession(session.getSessionId());
        assertThat(sessionService.getSession(session.getSessionId()).getStatus()).isEqualTo("1");
        assertThatThrownBy(() -> sessionService.endSession(session.getSessionId()))
                .isInstanceOf(ServiceException.class);
        assertThat(jdbc().queryForObject(
                "SELECT status FROM knows_interview_session WHERE session_id = ?",
                String.class, session.getSessionId())).isEqualTo("1");
    }

    @Test
    void clearContextSupportsAllAndRecentModesWithDefaultFiveRounds() {
        KnowsInterviewSession session = sessionFactory.createActive(1001L);
        chatRecordFactory.createRounds(session.getSessionId(), 7);

        chatService.clearContext(session.getSessionId(), "all", null);
        assertThat(chatService.getHistory(session.getSessionId())).isEmpty();

        chatRecordFactory.createRounds(session.getSessionId(), 7);
        chatService.clearContext(session.getSessionId(), "recent", 3);
        List<KnowsChatRecord> explicitRecent = chatService.getHistory(session.getSessionId());
        assertThat(explicitRecent).hasSize(6);
        assertThat(explicitRecent).extracting(KnowsChatRecord::getRoundNum)
                .containsOnly(5, 6, 7);

        KnowsInterviewSession defaultSession = sessionFactory.createActive(1001L);
        chatRecordFactory.createRounds(defaultSession.getSessionId(), 7);
        chatService.clearContext(defaultSession.getSessionId(), "recent", null);
        List<KnowsChatRecord> defaultRecent = chatService.getHistory(defaultSession.getSessionId());
        // 未传 keepRounds 时读取 sys_config knows.context.keepRounds=5，保留最近 5 轮
        assertThat(defaultRecent).hasSize(10);
        assertThat(defaultRecent).extracting(KnowsChatRecord::getRoundNum)
                .containsOnly(3, 4, 5, 6, 7);
    }

    @Test
    void sessionQueriesApplyRowLevelScopeByRole() {
        LoginUser userA = userFactory.createUser(5L);
        LoginUser userB = userFactory.createUser(5L);
        KnowsInterviewSession a1 = sessionFactory.createActive(userA.getUserId());
        KnowsInterviewSession a2 = sessionFactory.createEnded(userA.getUserId());
        KnowsInterviewSession b1 = sessionFactory.createActive(userB.getUserId());

        security.login(userA);
        IPage<KnowsSessionVo> pageA = sessionService.pageSessions(1, 10, null);
        assertThat(pageA.getTotal()).isEqualTo(2);
        assertThat(pageA.getRecords()).extracting(KnowsSessionVo::getSessionId)
                .containsExactlyInAnyOrder(a1.getSessionId(), a2.getSessionId());
        Set<String> ownersA = pageA.getRecords().stream()
                .map(KnowsSessionVo::getSessionId).collect(Collectors.toSet());
        assertThat(ownersA).containsOnly(a1.getSessionId(), a2.getSessionId());
        // S 范围下主键查询他人会话被拦截为 null
        assertThat(sessionService.getSession(b1.getSessionId())).isNull();
        assertThatThrownBy(() -> sessionService.getReviewDetail(b1.getSessionId()))
                .isInstanceOf(ServiceException.class);

        security.logout();
        LoginUser admin = userFactory.loadLoginUser(1L);
        security.login(admin);
        IPage<KnowsSessionVo> pageAdmin = sessionService.pageSessions(1, 10, null);
        assertThat(pageAdmin.getTotal()).isEqualTo(3);
        assertThat(pageAdmin.getRecords()).extracting(KnowsSessionVo::getSessionId)
                .contains(a1.getSessionId(), a2.getSessionId(), b1.getSessionId());
    }
}
