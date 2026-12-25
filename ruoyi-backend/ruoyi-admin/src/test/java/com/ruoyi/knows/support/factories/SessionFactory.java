package com.ruoyi.knows.support.factories;

import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.mapper.KnowsInterviewSessionMapper;
import org.springframework.stereotype.Component;

import java.util.Date;
import java.util.UUID;

/**
 * 会话造数：直接落库 knows_interview_session，指定归属用户与状态。
 */
@Component
public class SessionFactory {

    private final KnowsInterviewSessionMapper sessionMapper;

    public SessionFactory(KnowsInterviewSessionMapper sessionMapper) {
        this.sessionMapper = sessionMapper;
    }

    public KnowsInterviewSession create(Long userId, String status) {
        KnowsInterviewSession session = new KnowsInterviewSession();
        session.setSessionId("it-s-" + UUID.randomUUID().toString().replace("-", ""));
        session.setUserId(userId);
        session.setCareerId(1L);
        session.setCareerName("Java后端");
        session.setDifficultyLevel(3);
        session.setInterviewerId(1L);
        session.setInterviewerName("IT面试官");
        session.setRoleId(1L);
        session.setInterviewType("0");
        session.setStatus(status);
        session.setTotalRounds(0);
        session.setStartedAt(new Date());
        session.setCreateBy("it");
        session.setCreateTime(new Date());
        sessionMapper.insert(session);
        return session;
    }

    public KnowsInterviewSession createActive(Long userId) {
        return create(userId, "0");
    }

    public KnowsInterviewSession createEnded(Long userId) {
        KnowsInterviewSession session = create(userId, "1");
        session.setEndedAt(new Date());
        sessionMapper.updateById(session);
        return session;
    }

    public KnowsInterviewSession createArchived(Long userId) {
        KnowsInterviewSession session = create(userId, "2");
        session.setEndedAt(new Date());
        session.setArchivedAt(new Date());
        sessionMapper.updateById(session);
        return session;
    }
}
