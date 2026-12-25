package com.ruoyi.knows.support.ownership;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.domain.KnowsResume;
import com.ruoyi.knows.domain.KnowsResumeAnalysis;
import com.ruoyi.knows.domain.vo.KnowsResumeVo;
import com.ruoyi.knows.service.IKnowsKnowledgeService;
import com.ruoyi.knows.service.IKnowsResumeService;
import com.ruoyi.knows.service.IKnowsSessionService;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import com.ruoyi.knows.support.factories.KnowledgeFactory;
import com.ruoyi.knows.support.factories.ResumeFactory;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.SessionFactory;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L2 独立隔离库：归属越权校验（简历/知识/会话）。
 */
class OwnershipIsolationIT extends AbstractIsolatedDbIT {

    @Autowired
    private IKnowsResumeService resumeService;
    @Autowired
    private IKnowsKnowledgeService knowledgeService;
    @Autowired
    private IKnowsSessionService sessionService;
    @Autowired
    private TestUserFactory userFactory;
    @Autowired
    private ResumeFactory resumeFactory;
    @Autowired
    private KnowledgeFactory knowledgeFactory;
    @Autowired
    private SessionFactory sessionFactory;
    @Autowired
    private SecurityTestSupport security;

    @Test
    void resumeIsOnlyVisibleAndManageableByOwner() {
        LoginUser owner = userFactory.createUser(5L);
        LoginUser other = userFactory.createUser(5L);
        KnowsResume resume = resumeFactory.createResume(owner.getUserId());
        KnowsResumeAnalysis analysis = resumeFactory.createAnalysis(
                resume.getResumeId(), owner.getUserId(), IKnowsResumeService.ST_DONE);

        security.login(owner);
        KnowsResumeVo detail = resumeService.getResumeDetail(resume.getResumeId());
        assertThat(detail.getResumeId()).isEqualTo(resume.getResumeId());
        assertThat(resumeService.getAnalysis(analysis.getAnalysisId()).getAnalysisId())
                .isEqualTo(analysis.getAnalysisId());
        assertThat(resumeService.pageResumes(1, 10, null, null).getTotal()).isEqualTo(1);

        security.logout();
        security.login(other);
        assertThat(resumeService.pageResumes(1, 10, null, null).getTotal()).isZero();
        assertThatThrownBy(() -> resumeService.getResumeDetail(resume.getResumeId()))
                .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> resumeService.getAnalysis(analysis.getAnalysisId()))
                .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> resumeService.deleteResumeById(resume.getResumeId()))
                .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> resumeService.download(resume.getResumeId()))
                .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> resumeService.buildInterviewDigest(resume.getResumeId()))
                .isInstanceOf(ServiceException.class);

        KnowsResume forged = new KnowsResume();
        forged.setResumeId(resume.getResumeId());
        forged.setResumeName("hacked");
        assertThatThrownBy(() -> resumeService.updateResume(forged))
                .isInstanceOf(ServiceException.class);
        // 越权调用不得软删或改写归属人数据
        assertThat(jdbc().queryForObject(
                "SELECT resume_name FROM knows_resume WHERE resume_id = ?", String.class, resume.getResumeId()))
                .isEqualTo(resume.getResumeName());
    }

    @Test
    void adminCannotReadOtherUsersResume() {
        LoginUser owner = userFactory.createUser(5L);
        KnowsResume resume = resumeFactory.createResume(owner.getUserId());
        LoginUser admin = userFactory.loadLoginUser(1L);

        security.login(admin);
        assertThatThrownBy(() -> resumeService.getResumeDetail(resume.getResumeId()))
                .isInstanceOf(ServiceException.class);
        assertThat(resumeService.pageResumes(1, 10, null, null).getTotal()).isZero();
    }

    @Test
    void knowledgePrivateRecordCannotBeReadOrManagedByOthers() {
        LoginUser owner = userFactory.createUser(5L);
        LoginUser other = userFactory.createUser(5L);
        LoginUser admin = userFactory.loadLoginUser(1L);
        KnowsKnowledge privateKnowledge = knowledgeFactory.createPrivate(
                owner.getUserId(), "IT-private-knowledge", "private body");
        KnowsKnowledge publicKnowledge = knowledgeFactory.createPublic(
                other.getUserId(), "IT-public-knowledge", "public body");

        security.login(owner);
        assertThat(knowledgeService.selectKnowledgeById(privateKnowledge.getKnowledgeId()).getKnowledgeId())
                .isEqualTo(privateKnowledge.getKnowledgeId());

        security.logout();
        security.login(other);
        assertThat(knowledgeService.selectKnowledgeById(publicKnowledge.getKnowledgeId()).getKnowledgeId())
                .isEqualTo(publicKnowledge.getKnowledgeId());
        assertThatThrownBy(() -> knowledgeService.selectKnowledgeById(privateKnowledge.getKnowledgeId()))
                .isInstanceOf(ServiceException.class);

        KnowsKnowledge edit = new KnowsKnowledge();
        edit.setKnowledgeId(privateKnowledge.getKnowledgeId());
        edit.setTitle("hacked-title");
        assertThatThrownBy(() -> knowledgeService.updateKnowledge(edit))
                .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> knowledgeService.deleteKnowledgeById(privateKnowledge.getKnowledgeId()))
                .isInstanceOf(ServiceException.class);
        assertThat(jdbc().queryForObject(
                "SELECT title FROM knows_knowledge WHERE knowledge_id = ?", String.class,
                privateKnowledge.getKnowledgeId())).isEqualTo("IT-private-knowledge");

        security.logout();
        security.login(admin);
        assertThat(knowledgeService.selectKnowledgeById(privateKnowledge.getKnowledgeId()).getKnowledgeId())
                .isEqualTo(privateKnowledge.getKnowledgeId());
    }

    @Test
    void sessionOperationsRejectNonOwner() {
        LoginUser owner = userFactory.createUser(5L);
        LoginUser other = userFactory.createUser(5L);
        KnowsInterviewSession session = sessionFactory.createActive(owner.getUserId());

        security.login(owner);
        assertThat(sessionService.validateActive(session.getSessionId()).getSessionId())
                .isEqualTo(session.getSessionId());
        assertThat(sessionService.getReviewDetail(session.getSessionId()).getSessionId())
                .isEqualTo(session.getSessionId());

        security.logout();
        security.login(other);
        assertThatThrownBy(() -> sessionService.validateActive(session.getSessionId()))
                .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> sessionService.validateOwnership(session.getSessionId()))
                .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> sessionService.getReviewDetail(session.getSessionId()))
                .isInstanceOf(ServiceException.class);
        assertThatThrownBy(() -> sessionService.endSession(session.getSessionId()))
                .isInstanceOf(ServiceException.class);
        // 越权结束失败后状态仍为进行中
        assertThat(jdbc().queryForObject(
                "SELECT status FROM knows_interview_session WHERE session_id = ?", String.class,
                session.getSessionId())).isEqualTo("0");
    }
}
