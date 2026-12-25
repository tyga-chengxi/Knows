package com.ruoyi.knows.support.knowledge;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.common.KnowsTagPermissionChecker;
import com.ruoyi.knows.domain.KnowsCareer;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.domain.KnowsInterviewer;
import com.ruoyi.knows.domain.KnowsJobApplication;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.domain.KnowsPromptTemplate;
import com.ruoyi.knows.domain.KnowsResume;
import com.ruoyi.knows.service.IKnowsJobApplicationService;
import com.ruoyi.knows.service.IKnowsKnowledgeService;
import com.ruoyi.knows.service.IKnowsResumeService;
import com.ruoyi.knows.service.IKnowsSessionService;
import com.ruoyi.knows.service.KnowsCareerService;
import com.ruoyi.knows.service.KnowsInterviewerService;
import com.ruoyi.knows.service.KnowsPromptTemplateService;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import com.ruoyi.knows.support.factories.KnowledgeFactory;
import com.ruoyi.knows.support.factories.ResumeFactory;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.SessionFactory;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L2 独立隔离库：阶段 5 知识库标签/归属权限、职业-面试官-模板归属、管理员会话可读但简历/投递仍仅本人。
 */
class Stage5KnowledgePermissionIT extends AbstractIsolatedDbIT {

    @Autowired
    private IKnowsKnowledgeService knowledgeService;
    @Autowired
    private KnowsTagPermissionChecker tagPermissionChecker;
    @Autowired
    private KnowsCareerService careerService;
    @Autowired
    private KnowsInterviewerService interviewerService;
    @Autowired
    private KnowsPromptTemplateService templateService;
    @Autowired
    private IKnowsSessionService sessionService;
    @Autowired
    private IKnowsResumeService resumeService;
    @Autowired
    private IKnowsJobApplicationService applicationService;
    @Autowired
    private TestUserFactory userFactory;
    @Autowired
    private KnowledgeFactory knowledgeFactory;
    @Autowired
    private SessionFactory sessionFactory;
    @Autowired
    private ResumeFactory resumeFactory;
    @Autowired
    private SecurityTestSupport security;

    private final List<Long> createdTemplateIds = new ArrayList<>();
    private final List<Long> createdInterviewerIds = new ArrayList<>();
    private final List<Long> createdCareerIds = new ArrayList<>();

    /** 职业/面试官/模板不在基类清理清单内，用例结束物理清理，避免污染后续用例 */
    @AfterEach
    void cleanupCreatedConfigRows() {
        for (Long id : createdTemplateIds) {
            if (id != null) {
                jdbc().update("DELETE FROM knows_prompt_template WHERE template_id = ?", id);
            }
        }
        for (Long id : createdInterviewerIds) {
            if (id != null) {
                jdbc().update("DELETE FROM knows_interviewer WHERE interviewer_id = ?", id);
            }
        }
        for (Long id : createdCareerIds) {
            if (id != null) {
                jdbc().update("DELETE FROM knows_knowledge WHERE career_id = ?", id);
                jdbc().update("DELETE FROM knows_career WHERE career_id = ?", id);
            }
        }
        createdTemplateIds.clear();
        createdInterviewerIds.clear();
        createdCareerIds.clear();
    }

    @Test
    void seekerKnowledgeListAndDetailEnforceTagQueryAndRowRules() {
        LoginUser userA = userFactory.createUser(5L);
        LoginUser userB = userFactory.createUser(5L);
        knowledgeFactory.grantTagPermission(5L, "T1", KnowsTagPermissionChecker.PERM_QUERY);

        KnowsKnowledge pubNoTag = knowledgeFactory.createPublic(userB.getUserId(), "IT-pub-no-tag", "body");
        KnowsKnowledge ownPrivateNoTag = knowledgeFactory.createPrivate(userA.getUserId(), "IT-own-private", "body");
        KnowsKnowledge otherPrivateNoTag = knowledgeFactory.createPrivate(userB.getUserId(), "IT-other-private", "body");
        KnowsKnowledge pubT1 = knowledgeFactory.create(userB.getUserId(), "IT-pub-t1", "body", "ITT1", "1", null, "0");
        KnowsKnowledge pubT2 = knowledgeFactory.create(userB.getUserId(), "IT-pub-t2", "body", "ITT2", "1", null, "0");
        KnowsKnowledge pubT1T2 = knowledgeFactory.create(userB.getUserId(), "IT-pub-t1t2", "body",
                "ITT1,ITT2", "1", null, "0");
        KnowsKnowledge ownPrivateT2 = knowledgeFactory.create(userA.getUserId(), "IT-own-private-t2", "body",
                "ITT2", "0", null, "0");
        KnowsKnowledge disabledPublic = knowledgeFactory.create(userB.getUserId(), "IT-disabled-pub", "body",
                null, "1", null, "1");
        KnowsKnowledge privateT1 = knowledgeFactory.create(userB.getUserId(), "IT-private-t1", "body",
                "ITT1", "0", null, "0");

        security.login(userA);
        assertThat(tagPermissionChecker.queryableTags()).containsExactly("ITT1");

        List<Long> visibleIds = knowledgeService.selectKnowledgeList(null).stream()
                .map(KnowsKnowledge::getKnowledgeId).toList();
        assertThat(visibleIds).containsExactlyInAnyOrder(
                pubNoTag.getKnowledgeId(), ownPrivateNoTag.getKnowledgeId(), pubT1.getKnowledgeId());

        IPage<KnowsKnowledge> page = knowledgeService.pageKnowledge(new Page<>(1, 10), null);
        assertThat(page.getTotal()).isEqualTo(3);
        assertThat(page.getRecords()).extracting(KnowsKnowledge::getKnowledgeId).containsExactlyInAnyOrder(
                pubNoTag.getKnowledgeId(), ownPrivateNoTag.getKnowledgeId(), pubT1.getKnowledgeId());

        assertThat(knowledgeService.selectKnowledgeById(pubNoTag.getKnowledgeId()).getKnowledgeId())
                .isEqualTo(pubNoTag.getKnowledgeId());
        assertThat(knowledgeService.selectKnowledgeById(ownPrivateNoTag.getKnowledgeId()).getKnowledgeId())
                .isEqualTo(ownPrivateNoTag.getKnowledgeId());
        assertThat(knowledgeService.selectKnowledgeById(pubT1.getKnowledgeId()).getKnowledgeId())
                .isEqualTo(pubT1.getKnowledgeId());
        assertThatThrownBy(() -> knowledgeService.selectKnowledgeById(pubT2.getKnowledgeId()))
                .isInstanceOf(ServiceException.class).hasMessage("无该知识库标签[ITT2]的操作权限");
        assertThatThrownBy(() -> knowledgeService.selectKnowledgeById(ownPrivateT2.getKnowledgeId()))
                .isInstanceOf(ServiceException.class).hasMessage("无该知识库标签[ITT2]的操作权限");
        assertThatThrownBy(() -> knowledgeService.selectKnowledgeById(pubT1T2.getKnowledgeId()))
                .isInstanceOf(ServiceException.class).hasMessage("无该知识库标签[ITT2]的操作权限");
        assertThatThrownBy(() -> knowledgeService.selectKnowledgeById(otherPrivateNoTag.getKnowledgeId()))
                .isInstanceOf(ServiceException.class).hasMessage("无权访问该知识条目");
        assertThatThrownBy(() -> knowledgeService.selectKnowledgeById(disabledPublic.getKnowledgeId()))
                .isInstanceOf(ServiceException.class).hasMessage("无权访问该知识条目");
        assertThatThrownBy(() -> knowledgeService.selectKnowledgeById(privateT1.getKnowledgeId()))
                .isInstanceOf(ServiceException.class).hasMessage("无权访问该知识条目");
    }

    @Test
    void multiRoleUnionsQueryableTagsAndMultiTagRowNeedsAllTags() {
        LoginUser baseUser = userFactory.createUser(5L);
        LoginUser other = userFactory.createUser(5L);
        jdbc().update("INSERT INTO sys_user_role(user_id, role_id) VALUES (?, ?)", baseUser.getUserId(), 4L);
        LoginUser multiRoleUser = userFactory.loadLoginUser(baseUser.getUserId());
        knowledgeFactory.grantTagPermission(5L, "T1", KnowsTagPermissionChecker.PERM_QUERY);
        knowledgeFactory.grantTagPermission(4L, "T2", KnowsTagPermissionChecker.PERM_QUERY);

        KnowsKnowledge pubT1 = knowledgeFactory.create(other.getUserId(), "IT-pub-t1", "body",
                "ITT1", "1", null, "0");
        KnowsKnowledge pubT2 = knowledgeFactory.create(other.getUserId(), "IT-pub-t2", "body",
                "ITT2", "1", null, "0");
        KnowsKnowledge pubT1T2 = knowledgeFactory.create(other.getUserId(), "IT-pub-t1t2", "body",
                "ITT1,ITT2", "1", null, "0");
        knowledgeFactory.create(other.getUserId(), "IT-pub-t2t3", "body", "ITT2,ITT3", "1", null, "0");

        security.login(multiRoleUser);
        assertThat(tagPermissionChecker.queryableTags()).containsExactlyInAnyOrder("ITT1", "ITT2");
        List<Long> visibleIds = knowledgeService.selectKnowledgeList(null).stream()
                .map(KnowsKnowledge::getKnowledgeId).toList();
        assertThat(visibleIds).containsExactlyInAnyOrder(
                pubT1.getKnowledgeId(), pubT2.getKnowledgeId(), pubT1T2.getKnowledgeId());
        assertThat(knowledgeService.selectKnowledgeById(pubT1T2.getKnowledgeId()).getKnowledgeId())
                .isEqualTo(pubT1T2.getKnowledgeId());
    }

    @Test
    void emptyRolesDenyTaggedOperationsAndOnlyShowUntaggedVisibleRows() {
        LoginUser user = userFactory.createUser(5L);
        LoginUser other = userFactory.createUser(5L);
        knowledgeFactory.grantTagPermission(5L, "T1", KnowsTagPermissionChecker.PERM_QUERY);
        KnowsKnowledge pubNoTag = knowledgeFactory.createPublic(other.getUserId(), "IT-pub-no-tag", "body");
        KnowsKnowledge ownPrivateNoTag = knowledgeFactory.createPrivate(user.getUserId(), "IT-own-private", "body");
        KnowsKnowledge pubT1 = knowledgeFactory.create(other.getUserId(), "IT-pub-t1", "body",
                "ITT1", "1", null, "0");

        jdbc().update("DELETE FROM sys_user_role WHERE user_id = ?", user.getUserId());
        LoginUser noRoleUser = userFactory.loadLoginUser(user.getUserId());
        security.login(noRoleUser);

        assertThat(tagPermissionChecker.queryableTags()).isEmpty();
        List<Long> visibleIds = knowledgeService.selectKnowledgeList(null).stream()
                .map(KnowsKnowledge::getKnowledgeId).toList();
        assertThat(visibleIds).containsExactlyInAnyOrder(
                pubNoTag.getKnowledgeId(), ownPrivateNoTag.getKnowledgeId());
        assertThat(knowledgeService.selectKnowledgeById(pubNoTag.getKnowledgeId()).getKnowledgeId())
                .isEqualTo(pubNoTag.getKnowledgeId());
        assertThatThrownBy(() -> knowledgeService.selectKnowledgeById(pubT1.getKnowledgeId()))
                .isInstanceOf(ServiceException.class).hasMessage("当前账号无可用角色，无权操作该知识库标签");

        KnowsKnowledge noTagInsert = new KnowsKnowledge();
        noTagInsert.setTitle("IT-no-role-insert");
        noTagInsert.setContent("body");
        noTagInsert.setIsPublic("0");
        assertThatThrownBy(() -> knowledgeService.insertKnowledge(noTagInsert))
                .isInstanceOf(ServiceException.class).hasMessage("无权操作无标签知识条目");

        KnowsKnowledge taggedInsert = new KnowsKnowledge();
        taggedInsert.setTitle("IT-no-role-tagged");
        taggedInsert.setContent("body");
        taggedInsert.setTags("ITT1");
        taggedInsert.setIsPublic("0");
        assertThatThrownBy(() -> knowledgeService.insertKnowledge(taggedInsert))
                .isInstanceOf(ServiceException.class).hasMessage("当前账号无可用角色，无权操作该知识库标签");
    }

    @Test
    void seekerInsertUpdateAndDeleteEnforceTagBitsOwnershipAndPublicGuard() {
        LoginUser userA = userFactory.createUser(5L);
        LoginUser userB = userFactory.createUser(5L);
        knowledgeFactory.grantTagPermission(5L, "T1",
                KnowsTagPermissionChecker.PERM_QUERY | KnowsTagPermissionChecker.PERM_EDIT);
        knowledgeFactory.grantTagPermission(5L, "T3", KnowsTagPermissionChecker.PERM_ADD);
        security.login(userA);

        KnowsKnowledge noTag = new KnowsKnowledge();
        noTag.setTitle("IT-no-tag");
        noTag.setContent("body");
        noTag.setIsPublic("0");
        assertThatThrownBy(() -> knowledgeService.insertKnowledge(noTag))
                .isInstanceOf(ServiceException.class).hasMessage("无权操作无标签知识条目");

        KnowsKnowledge noAddBit = new KnowsKnowledge();
        noAddBit.setTitle("IT-no-add-bit");
        noAddBit.setContent("body");
        noAddBit.setTags("ITT1");
        noAddBit.setIsPublic("0");
        assertThatThrownBy(() -> knowledgeService.insertKnowledge(noAddBit))
                .isInstanceOf(ServiceException.class).hasMessage("无该知识库标签[ITT1]的操作权限");

        KnowsKnowledge forged = new KnowsKnowledge();
        forged.setTitle("IT-seeker-insert");
        forged.setContent("body");
        forged.setTags("ITT3");
        forged.setIsPublic("0");
        forged.setUserId(userB.getUserId());
        assertThat(knowledgeService.insertKnowledge(forged)).isEqualTo(1);
        assertThat(forged.getKnowledgeId()).isNotNull();
        assertThat(jdbc().queryForObject("SELECT user_id FROM knows_knowledge WHERE knowledge_id = ?",
                Long.class, forged.getKnowledgeId())).isEqualTo(userA.getUserId());
        assertThat(jdbc().queryForObject("SELECT is_public FROM knows_knowledge WHERE knowledge_id = ?",
                String.class, forged.getKnowledgeId())).isEqualTo("0");

        KnowsKnowledge publicAttempt = new KnowsKnowledge();
        publicAttempt.setTitle("IT-seeker-public-attempt");
        publicAttempt.setContent("body");
        publicAttempt.setTags("ITT3");
        publicAttempt.setIsPublic("1");
        assertThatThrownBy(() -> knowledgeService.insertKnowledge(publicAttempt))
                .isInstanceOf(ServiceException.class).hasMessage("无权将知识设置为公开");
        assertThat(jdbc().queryForObject("SELECT COUNT(*) FROM knows_knowledge WHERE title = ?",
                Long.class, "IT-seeker-public-attempt")).isZero();

        KnowsKnowledge existing = knowledgeFactory.create(userA.getUserId(), "IT-existing-private", "body",
                "ITT1", "0", null, "0");
        KnowsKnowledge editToPublic = new KnowsKnowledge();
        editToPublic.setKnowledgeId(existing.getKnowledgeId());
        editToPublic.setTitle("IT-edit-to-public");
        editToPublic.setTags("ITT1");
        editToPublic.setIsPublic("1");
        assertThatThrownBy(() -> knowledgeService.updateKnowledge(editToPublic))
                .isInstanceOf(ServiceException.class).hasMessage("无权将知识设置为公开");
        assertThat(jdbc().queryForObject("SELECT title FROM knows_knowledge WHERE knowledge_id = ?",
                String.class, existing.getKnowledgeId())).isEqualTo("IT-existing-private");

        KnowsKnowledge editOk = new KnowsKnowledge();
        editOk.setKnowledgeId(existing.getKnowledgeId());
        editOk.setTitle("IT-edited-private");
        editOk.setTags("ITT1");
        editOk.setIsPublic("0");
        editOk.setUserId(userB.getUserId());
        assertThat(knowledgeService.updateKnowledge(editOk)).isEqualTo(1);
        assertThat(jdbc().queryForObject(
                "SELECT CONCAT(title, ':', user_id) FROM knows_knowledge WHERE knowledge_id = ?",
                String.class, existing.getKnowledgeId()))
                .isEqualTo("IT-edited-private:" + userA.getUserId());

        // 更新既有公开行（请求体 isPublic 为空时按 DB 现值 effectivePublic 校验）
        KnowsKnowledge existingPublic = knowledgeFactory.create(userA.getUserId(), "IT-existing-public", "body",
                "ITT1", "1", null, "0");
        KnowsKnowledge editExistingPublic = new KnowsKnowledge();
        editExistingPublic.setKnowledgeId(existingPublic.getKnowledgeId());
        editExistingPublic.setTitle("IT-hacked-public");
        editExistingPublic.setTags("ITT1");
        assertThatThrownBy(() -> knowledgeService.updateKnowledge(editExistingPublic))
                .isInstanceOf(ServiceException.class).hasMessage("无权将知识设置为公开");
        assertThat(jdbc().queryForObject("SELECT title FROM knows_knowledge WHERE knowledge_id = ?",
                String.class, existingPublic.getKnowledgeId())).isEqualTo("IT-existing-public");

        // 缺删除位/上传位均被拒绝
        assertThatThrownBy(() -> knowledgeService.deleteKnowledgeById(existing.getKnowledgeId()))
                .isInstanceOf(ServiceException.class).hasMessage("无该知识库标签[ITT1]的操作权限");
        assertThatThrownBy(() -> knowledgeService.upload(null, null, "src", "0", null))
                .isInstanceOf(ServiceException.class).hasMessage("无权操作无标签知识条目");
        assertThatThrownBy(() -> knowledgeService.upload(null, "ITT1", "src", "0", null))
                .isInstanceOf(ServiceException.class).hasMessage("无该知识库标签[ITT1]的操作权限");
    }

    @Test
    void knowledgeOperatorRole3CanManagePublicUntaggedKnowledge() {
        LoginUser operator = userFactory.createUser(3L);
        LoginUser other = userFactory.createUser(5L);
        KnowsKnowledge otherPublic = knowledgeFactory.createPublic(other.getUserId(), "IT-other-public", "body");
        security.login(operator);

        assertThat(tagPermissionChecker.queryableTags()).isEmpty();
        KnowsKnowledge ownPrivate = new KnowsKnowledge();
        ownPrivate.setTitle("IT-op-private");
        ownPrivate.setContent("body");
        ownPrivate.setIsPublic("0");
        ownPrivate.setUserId(other.getUserId());
        assertThat(knowledgeService.insertKnowledge(ownPrivate)).isEqualTo(1);
        assertThat(jdbc().queryForObject("SELECT user_id FROM knows_knowledge WHERE knowledge_id = ?",
                Long.class, ownPrivate.getKnowledgeId())).isEqualTo(operator.getUserId());

        KnowsKnowledge ownPublic = new KnowsKnowledge();
        ownPublic.setTitle("IT-op-public");
        ownPublic.setContent("body");
        ownPublic.setIsPublic("1");
        assertThat(knowledgeService.insertKnowledge(ownPublic)).isEqualTo(1);
        assertThat(jdbc().queryForObject("SELECT is_public FROM knows_knowledge WHERE knowledge_id = ?",
                String.class, ownPublic.getKnowledgeId())).isEqualTo("1");

        List<Long> visibleIds = knowledgeService.selectKnowledgeList(null).stream()
                .map(KnowsKnowledge::getKnowledgeId).toList();
        assertThat(visibleIds).containsExactlyInAnyOrder(
                ownPrivate.getKnowledgeId(), ownPublic.getKnowledgeId(), otherPublic.getKnowledgeId());

        KnowsKnowledge editOtherPublic = new KnowsKnowledge();
        editOtherPublic.setKnowledgeId(otherPublic.getKnowledgeId());
        editOtherPublic.setTitle("IT-op-renamed");
        assertThat(knowledgeService.updateKnowledge(editOtherPublic)).isEqualTo(1);
        assertThat(jdbc().queryForObject("SELECT title FROM knows_knowledge WHERE knowledge_id = ?",
                String.class, otherPublic.getKnowledgeId())).isEqualTo("IT-op-renamed");
        assertThat(knowledgeService.deleteKnowledgeById(ownPrivate.getKnowledgeId())).isEqualTo(1);
        assertThat(knowledgeService.selectKnowledgeById(ownPrivate.getKnowledgeId())).isNull();
    }

    @Test
    void careerInterviewerTemplateOwnershipIsolationAndOperatorPublicManage() {
        LoginUser userA = userFactory.createUser(5L);
        LoginUser userB = userFactory.createUser(5L);
        LoginUser operator = userFactory.createUser(3L);

        // 普通用户不能创建公共职业/公共面试官；个人职业/模板/面试官归属服务端强制
        security.login(userA);
        KnowsCareer publicAttempt = new KnowsCareer();
        publicAttempt.setCareerName("IT-public-attempt");
        publicAttempt.setStatus("0");
        publicAttempt.setOwnerType("P");
        assertThatThrownBy(() -> careerService.insertCareer(publicAttempt))
                .isInstanceOf(ServiceException.class).hasMessage("无权创建公共职业");

        KnowsCareer careerA = new KnowsCareer();
        careerA.setCareerName("IT-career-A");
        careerA.setStatus("0");
        careerA.setOwnerType("U");
        assertThat(careerService.insertCareer(careerA)).isEqualTo(1);
        createdCareerIds.add(careerA.getCareerId());
        assertThat(jdbc().queryForObject(
                "SELECT CONCAT(owner_type, ':', owner_user_id) FROM knows_career WHERE career_id = ?",
                String.class, careerA.getCareerId()))
                .isEqualTo("U:" + userA.getUserId());

        KnowsCareer hijack = new KnowsCareer();
        hijack.setCareerId(careerA.getCareerId());
        hijack.setCareerName("IT-career-A2");
        hijack.setOwnerType("P");
        hijack.setOwnerUserId(0L);
        assertThat(careerService.updateCareer(hijack)).isEqualTo(1);
        assertThat(jdbc().queryForObject(
                "SELECT CONCAT(owner_type, ':', owner_user_id) FROM knows_career WHERE career_id = ?",
                String.class, careerA.getCareerId()))
                .isEqualTo("U:" + userA.getUserId());

        KnowsPromptTemplate templateA = new KnowsPromptTemplate();
        templateA.setCareerId(careerA.getCareerId());
        templateA.setDifficultyLevel(1);
        templateA.setSystemPrompt("IT prompt A");
        templateA.setStatus("0");
        assertThat(templateService.insertTemplate(templateA)).isEqualTo(1);
        createdTemplateIds.add(templateA.getTemplateId());

        KnowsInterviewer interviewerA = new KnowsInterviewer();
        interviewerA.setCareerId(careerA.getCareerId());
        interviewerA.setInterviewerName("IT-interviewer-A");
        interviewerA.setOwnerType("U");
        interviewerA.setStatus("0");
        assertThat(interviewerService.insertInterviewer(interviewerA)).isEqualTo(1);
        createdInterviewerIds.add(interviewerA.getInterviewerId());
        assertThat(jdbc().queryForObject(
                "SELECT CONCAT(owner_type, ':', owner_user_id) FROM knows_interviewer WHERE interviewer_id = ?",
                String.class, interviewerA.getInterviewerId()))
                .isEqualTo("U:" + userA.getUserId());
        assertThat(interviewerService.selectInterviewerById(interviewerA.getInterviewerId()).getInterviewerId())
                .isEqualTo(interviewerA.getInterviewerId());

        KnowsInterviewer publicInterviewer = new KnowsInterviewer();
        publicInterviewer.setCareerId(careerA.getCareerId());
        publicInterviewer.setInterviewerName("IT-public-interviewer-attempt");
        publicInterviewer.setOwnerType("P");
        assertThatThrownBy(() -> interviewerService.insertInterviewer(publicInterviewer))
                .isInstanceOf(ServiceException.class).hasMessage("无权创建公共面试官");

        // userB 不能修改/删除/挂载 userA 的职业、模板、面试官
        security.logout();
        security.login(userB);
        KnowsCareer editCareerB = new KnowsCareer();
        editCareerB.setCareerId(careerA.getCareerId());
        editCareerB.setCareerName("hacked");
        assertThatThrownBy(() -> careerService.updateCareer(editCareerB))
                .isInstanceOf(ServiceException.class).hasMessage("无权修改该职业");
        assertThatThrownBy(() -> careerService.deleteCareerById(careerA.getCareerId()))
                .isInstanceOf(ServiceException.class).hasMessage("无权删除该职业");
        KnowsCareer statusCareerB = new KnowsCareer();
        statusCareerB.setCareerId(careerA.getCareerId());
        statusCareerB.setStatus("1");
        assertThatThrownBy(() -> careerService.updateCareerStatus(statusCareerB))
                .isInstanceOf(ServiceException.class).hasMessage("无权修改该职业状态");

        KnowsPromptTemplate templateAttemptB = new KnowsPromptTemplate();
        templateAttemptB.setCareerId(careerA.getCareerId());
        templateAttemptB.setDifficultyLevel(2);
        templateAttemptB.setSystemPrompt("IT prompt B");
        assertThatThrownBy(() -> templateService.insertTemplate(templateAttemptB))
                .isInstanceOf(ServiceException.class).hasMessage("无权操作该职业下的模板");
        assertThatThrownBy(() -> templateService.selectTemplatesByCareer(careerA.getCareerId()))
                .isInstanceOf(ServiceException.class).hasMessage("无权操作该职业下的模板");
        KnowsPromptTemplate editTemplateA = new KnowsPromptTemplate();
        editTemplateA.setTemplateId(templateA.getTemplateId());
        editTemplateA.setSystemPrompt("hacked");
        assertThatThrownBy(() -> templateService.updateTemplate(editTemplateA))
                .isInstanceOf(ServiceException.class).hasMessage("无权操作该职业下的模板");
        assertThatThrownBy(() -> templateService.deleteTemplateById(templateA.getTemplateId()))
                .isInstanceOf(ServiceException.class).hasMessage("无权操作该职业下的模板");

        KnowsInterviewer attachAttemptB = new KnowsInterviewer();
        attachAttemptB.setCareerId(careerA.getCareerId());
        attachAttemptB.setInterviewerName("IT-attach-attempt");
        assertThatThrownBy(() -> interviewerService.insertInterviewer(attachAttemptB))
                .isInstanceOf(ServiceException.class).hasMessage("无权使用该职业");
        KnowsInterviewer editInterviewerA = new KnowsInterviewer();
        editInterviewerA.setInterviewerId(interviewerA.getInterviewerId());
        editInterviewerA.setInterviewerName("hacked");
        assertThatThrownBy(() -> interviewerService.updateInterviewer(editInterviewerA))
                .isInstanceOf(ServiceException.class).hasMessage("无权修改该面试官");
        assertThatThrownBy(() -> interviewerService.deleteInterviewerById(interviewerA.getInterviewerId()))
                .isInstanceOf(ServiceException.class).hasMessage("无权删除该面试官");
        KnowsInterviewer statusInterviewerA = new KnowsInterviewer();
        statusInterviewerA.setInterviewerId(interviewerA.getInterviewerId());
        statusInterviewerA.setStatus("1");
        assertThatThrownBy(() -> interviewerService.updateInterviewerStatus(statusInterviewerA))
                .isInstanceOf(ServiceException.class).hasMessage("无权修改该面试官状态");
        assertThatThrownBy(() -> interviewerService.selectInterviewerById(interviewerA.getInterviewerId()))
                .isInstanceOf(ServiceException.class).hasMessage("无权访问该面试官");

        // 编辑模板时显式传他人职业 ID：新旧职业都要可管理（新增的二次校验）
        KnowsCareer careerB = new KnowsCareer();
        careerB.setCareerName("IT-career-B");
        careerB.setStatus("0");
        careerB.setOwnerType("U");
        assertThat(careerService.insertCareer(careerB)).isEqualTo(1);
        createdCareerIds.add(careerB.getCareerId());
        KnowsPromptTemplate templateB = new KnowsPromptTemplate();
        templateB.setCareerId(careerB.getCareerId());
        templateB.setDifficultyLevel(1);
        templateB.setSystemPrompt("IT prompt B own");
        templateB.setStatus("0");
        assertThat(templateService.insertTemplate(templateB)).isEqualTo(1);
        createdTemplateIds.add(templateB.getTemplateId());
        KnowsPromptTemplate moveToA = new KnowsPromptTemplate();
        moveToA.setTemplateId(templateB.getTemplateId());
        moveToA.setCareerId(careerA.getCareerId());
        moveToA.setSystemPrompt("hacked move");
        assertThatThrownBy(() -> templateService.updateTemplate(moveToA))
                .isInstanceOf(ServiceException.class).hasMessage("无权操作该职业下的模板");
        assertThat(jdbc().queryForObject(
                "SELECT career_id FROM knows_prompt_template WHERE template_id = ?",
                Long.class, templateB.getTemplateId())).isEqualTo(careerB.getCareerId());

        // 知识库运营管理员（role_key=knowledge）可管理公共职业及其模板/面试官
        security.logout();
        security.login(operator);
        KnowsCareer publicCareer = new KnowsCareer();
        publicCareer.setCareerName("IT-public-career");
        publicCareer.setStatus("0");
        publicCareer.setOwnerType("P");
        assertThat(careerService.insertCareer(publicCareer)).isEqualTo(1);
        createdCareerIds.add(publicCareer.getCareerId());
        assertThat(jdbc().queryForObject(
                "SELECT CONCAT(owner_type, ':', owner_user_id) FROM knows_career WHERE career_id = ?",
                String.class, publicCareer.getCareerId()))
                .isEqualTo("P:0");
        KnowsPromptTemplate publicTemplate = new KnowsPromptTemplate();
        publicTemplate.setCareerId(publicCareer.getCareerId());
        publicTemplate.setDifficultyLevel(1);
        publicTemplate.setSystemPrompt("IT public prompt");
        publicTemplate.setStatus("0");
        assertThat(templateService.insertTemplate(publicTemplate)).isEqualTo(1);
        createdTemplateIds.add(publicTemplate.getTemplateId());
        KnowsInterviewer publicIv = new KnowsInterviewer();
        publicIv.setCareerId(publicCareer.getCareerId());
        publicIv.setInterviewerName("IT-public-iv");
        publicIv.setOwnerType("P");
        publicIv.setStatus("0");
        assertThat(interviewerService.insertInterviewer(publicIv)).isEqualTo(1);
        createdInterviewerIds.add(publicIv.getInterviewerId());
        assertThat(templateService.selectTemplatesByCareer(publicCareer.getCareerId())).hasSize(1);
        KnowsCareer renamePublic = new KnowsCareer();
        renamePublic.setCareerId(publicCareer.getCareerId());
        renamePublic.setCareerName("IT-public-career-renamed");
        assertThat(careerService.updateCareer(renamePublic)).isEqualTo(1);
        assertThat(careerService.deleteCareerById(publicCareer.getCareerId())).isEqualTo(1);
        assertThat(careerService.selectCareerById(publicCareer.getCareerId())).isNull();
    }

    @Test
    void adminKeepsAllSessionsReadableButResumeAndApplicationStayOwnerOnly() {
        LoginUser userA = userFactory.createUser(5L);
        LoginUser userB = userFactory.createUser(5L);
        KnowsInterviewSession sessionA = sessionFactory.createActive(userA.getUserId());
        KnowsInterviewSession sessionB = sessionFactory.createEnded(userB.getUserId());
        KnowsResume resumeA = resumeFactory.createResume(userA.getUserId());
        KnowsKnowledge taggedPrivate = knowledgeFactory.create(userA.getUserId(), "IT-admin-tag-private", "body",
                "ITT9", "0", null, "0");

        security.login(userA);
        KnowsJobApplication applicationA = new KnowsJobApplication();
        applicationA.setCompanyName("IT-co-A");
        applicationA.setPositionName("Java");
        applicationA.setStatus("0");
        assertThat(applicationService.insertApplication(applicationA)).isEqualTo(1);
        assertThat(applicationA.getApplicationId()).isNotNull();
        assertThat(applicationService.getApplication(applicationA.getApplicationId()).getCompanyName())
                .isEqualTo("IT-co-A");
        assertThat(resumeService.getResumeDetail(resumeA.getResumeId()).getResumeId())
                .isEqualTo(resumeA.getResumeId());

        security.logout();
        LoginUser admin = userFactory.loadLoginUser(1L);
        security.login(admin);
        assertThat(sessionService.pageSessions(1, 10, null).getTotal()).isEqualTo(2);
        assertThat(sessionService.validateOwnership(sessionA.getSessionId()).getSessionId())
                .isEqualTo(sessionA.getSessionId());
        assertThat(sessionService.validateOwnership(sessionB.getSessionId()).getSessionId())
                .isEqualTo(sessionB.getSessionId());
        assertThat(knowledgeService.selectKnowledgeById(taggedPrivate.getKnowledgeId()).getKnowledgeId())
                .isEqualTo(taggedPrivate.getKnowledgeId());
        assertThat(knowledgeService.selectKnowledgeList(null)).extracting(KnowsKnowledge::getKnowledgeId)
                .containsExactly(taggedPrivate.getKnowledgeId());
        assertThatThrownBy(() -> resumeService.getResumeDetail(resumeA.getResumeId()))
                .isInstanceOf(ServiceException.class);
        assertThat(resumeService.pageResumes(1, 10, null, null).getTotal()).isZero();
        assertThatThrownBy(() -> applicationService.getApplication(applicationA.getApplicationId()))
                .isInstanceOf(ServiceException.class);
        assertThat(applicationService.pageApplications(1, 10, null, null, null).getTotal()).isZero();
        assertThat(jdbc().queryForObject("SELECT del_flag FROM knows_resume WHERE resume_id = ?",
                String.class, resumeA.getResumeId())).isEqualTo("0");
    }
}
