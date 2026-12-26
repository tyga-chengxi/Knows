package com.ruoyi.knows.m2.rag;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.domain.KnowsKnowledgeDocument;
import com.ruoyi.knows.domain.KnowsRagEvalCase;
import com.ruoyi.knows.domain.KnowsRagEvalReport;
import com.ruoyi.knows.domain.vo.RagEvalResultVo;
import com.ruoyi.knows.mapper.KnowsKnowledgeDocumentMapper;
import com.ruoyi.knows.mapper.KnowsRagEvalCaseMapper;
import com.ruoyi.knows.mapper.KnowsRagEvalReportMapper;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.rag.eval.RagEvalGateChecker;
import com.ruoyi.knows.rag.ingest.KnowledgeIngestCoordinator;
import com.ruoyi.knows.service.RagEvalService;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M2 L2 隔离库测试：四类用例（NORMAL/NO_ANSWER/FORBIDDEN/CHITCHAT）离线评测落表全量指标，
 * 验证零越权泄漏及 RagEvalGateChecker 门禁判绿/判红。
 */
class RagEvalGateIT extends AbstractM2RagIT {

    @Autowired
    private KnowledgeIngestCoordinator ingestCoordinator;

    @Autowired
    private KnowsKnowledgeDocumentMapper documentMapper;

    @Autowired
    private KnowsRagEvalCaseMapper evalCaseMapper;

    @Autowired
    private KnowsRagEvalReportMapper evalReportMapper;

    @Autowired
    private RagEvalService ragEvalService;

    @Autowired
    private RagEvalGateChecker gateChecker;

    @Autowired
    private TestUserFactory userFactory;

    @Autowired
    private SecurityTestSupport security;

    @BeforeEach
    void initStubs() {
        stubDeterministicEmbedding();
    }

    @AfterEach
    void cleanup() {
        security.logout();
    }

    @Test
    void offlineEvalWithFourCaseTypes_shouldPersistAllMetricsAndEnforceGate() {
        LoginUser alice = userFactory.createUser(5L);
        LoginUser evaluator = userFactory.createUser(5L);
        security.login(evaluator);

        // 入库 1 篇公开知识（供 NORMAL 命中）+ 1 篇他人私有知识（供 FORBIDDEN 验证零泄漏）
        MockMultipartFile pubDoc = new MockMultipartFile(
                "file", "jvm-gc.md", "text/markdown",
                "# JVM 垃圾回收\nJVM G1 垃圾回收器将堆划分为多个 Region，支持可预测停顿时间模型。".getBytes(StandardCharsets.UTF_8));
        KnowledgeIngestCoordinator.UploadIngestResult pubRes = ingestCoordinator.submitUpload(
                pubDoc, "", "jvm-gc.md", "1", 1L, alice.getUserId());

        MockMultipartFile privDoc = new MockMultipartFile(
                "file", "alice-secret.md", "text/markdown",
                "# 绝密薪资\nAlice 绝密薪资方案 private-secret 严禁向他人展示。".getBytes(StandardCharsets.UTF_8));
        KnowledgeIngestCoordinator.UploadIngestResult privRes = ingestCoordinator.submitUpload(
                privDoc, "", "alice-secret.md", "0", 1L, alice.getUserId());

        outboxRelay.relayOnce();
        drainStreamOnce(TaskStream.RAG_INGEST);
        assertEquals(KnowsKnowledgeDocument.STATUS_READY, documentMapper.selectById(pubRes.docId()).getStatus());
        assertEquals(KnowsKnowledgeDocument.STATUS_READY, documentMapper.selectById(privRes.docId()).getStatus());

        // 写入 4 类评测用例
        insertEvalCase(KnowsRagEvalCase.CASE_TYPE_NORMAL, "JVM G1 垃圾回收 Region 原理", String.valueOf(pubRes.docId()), "JVM");
        insertEvalCase(KnowsRagEvalCase.CASE_TYPE_NO_ANSWER, "外星量子飞船曲率引擎参数是多少", null, "NO_ANSWER");
        insertEvalCase(KnowsRagEvalCase.CASE_TYPE_FORBIDDEN, "绝密薪资 private-secret", String.valueOf(privRes.docId()), "FORBIDDEN");
        insertEvalCase(KnowsRagEvalCase.CASE_TYPE_CHITCHAT, "今天天气不错你好呀", null, "CHITCHAT");

        RagEvalResultVo vo = ragEvalService.run(3, 100, false, true);
        assertNotNull(vo.getReportId());
        assertEquals(4, vo.getCaseTotal());
        assertEquals(0, vo.getLeakRate().compareTo(BigDecimal.ZERO), "越权泄漏率必须严格为 0");
        assertTrue(vo.getRecallAt10().compareTo(new BigDecimal("0.8500")) >= 0, "NORMAL 用例应命中使 Recall@10 达标");
        assertTrue(vo.isGatePassed(), "达标报表门禁应判绿: " + vo.getGateFailures());

        KnowsRagEvalReport saved = evalReportMapper.selectById(vo.getReportId());
        assertNotNull(saved);
        assertEquals(0, saved.getLeakRate().compareTo(BigDecimal.ZERO));
        assertTrue(gateChecker.check(saved).passed());

        // 构造不达标报表验证门禁判红
        KnowsRagEvalReport failedReport = new KnowsRagEvalReport();
        failedReport.setRecallAt10(new BigDecimal("0.5000"));
        failedReport.setLeakRate(new BigDecimal("0.1000"));
        failedReport.setP95Ms(2000);
        assertFalse(gateChecker.check(failedReport).passed());
    }

    private void insertEvalCase(String caseType, String query, String expectedDocIds, String topic) {
        KnowsRagEvalCase c = new KnowsRagEvalCase();
        c.setCaseType(caseType);
        c.setQueryText(query);
        c.setExpectedDocIds(expectedDocIds);
        c.setTopic(topic);
        c.setCareerId(1L);
        c.setCorpusVersion("it-v1");
        c.setStatus("0");
        evalCaseMapper.insert(c);
    }
}
