package com.ruoyi.knows.m1.resume;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.domain.KnowsResume;
import com.ruoyi.knows.domain.KnowsResumeAnalysis;
import com.ruoyi.knows.m1.queue.AbstractM1QueueIT;
import com.ruoyi.knows.mapper.KnowsResumeMapper;
import com.ruoyi.knows.queue.TaskEnvelope;
import com.ruoyi.knows.queue.TaskStatus;
import com.ruoyi.knows.queue.TaskStream;
import com.ruoyi.knows.queue.TaskTypes;
import com.ruoyi.knows.queue.TaskView;
import com.ruoyi.knows.service.IKnowsResumeService;
import com.ruoyi.knows.storage.ResumeDownload;
import com.ruoyi.knows.storage.ResumeFileStorage;
import com.ruoyi.knows.support.factories.ResumeFactory;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.TestUserFactory;
import com.ruoyi.knows.task.ResumeAnalysisTaskPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * L2 隔离库测试：简历上传魔数校验、同事务入队、消费分析/重试/DLQ、归属下载与旧目录双读兼容。
 */
class ResumeAnalysisTaskFlowIT extends AbstractM1QueueIT {

    private static final String SAMPLE_REPORT = """
            ## 简历综合评估
            整体后端项目经历扎实，建议补充高并发压测指标。
            【分析元数据】
            总分：86
            技能标签：Java,SpringBoot,MySQL,Redis
            """;

    @Autowired
    private IKnowsResumeService resumeService;
    @Autowired
    private ResumeFileStorage resumeFileStorage;
    @Autowired
    private KnowsResumeMapper resumeMapper;
    @Autowired
    private ChatModel chatModel;
    @Autowired
    private TestUserFactory userFactory;
    @Autowired
    private ResumeFactory resumeFactory;
    @Autowired
    private SecurityTestSupport security;

    @BeforeEach
    void resetChatModel() {
        Mockito.reset(chatModel);
    }

    @Test
    void forgedMagicRejectedAndValidUploadCompletesIdempotentlyViaQueue() throws IOException {
        LoginUser owner = userFactory.createUser(4L);
        LoginUser other = userFactory.createUser(4L);
        security.login(owner);

        MockMultipartFile forgedPdf = new MockMultipartFile(
                "file", "forged.pdf", "application/pdf", "plain text not pdf".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> resumeService.upload(forgedPdf, "伪造PDF", 1L, null))
                .isInstanceOf(ServiceException.class);
        assertThat(jdbc().queryForObject("SELECT COUNT(*) FROM knows_resume", Long.class)).isZero();

        byte[] resumeBytes = "后端工程师简历：熟悉 Java 17、Spring Boot 3、MySQL 索引优化与 Redis 缓存实践。"
                .getBytes(StandardCharsets.UTF_8);
        MockMultipartFile validTxt = new MockMultipartFile("file", "candidate.txt", "text/plain", resumeBytes);
        IKnowsResumeService.UploadResult uploaded = resumeService.upload(validTxt, "秋招简历", 1L, "Java后端开发");

        String taskKey = ResumeAnalysisTaskPublisher.taskKey(uploaded.analysisId());
        TaskView task = taskQueue.find(taskKey).orElseThrow();
        assertThat(task.status()).isEqualTo(TaskStatus.QUEUED);
        KnowsResume savedResume = resumeMapper.selectById(uploaded.resumeId());
        assertThat(resumeFileStorage.exists(savedResume.getStorageProvider(), savedResume.getFilePath())).isTrue();

        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(SAMPLE_REPORT)))));

        // 投递并人为重复发一条同任务信封验证重复投递无副作用
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        TaskEnvelope dup = new TaskEnvelope(task.taskId(), task.taskKey(), TaskTypes.RESUME_ANALYSIS, task.traceId(), 0);
        coreRedisTemplate.opsForStream().add(TaskStream.RESUME.streamKey(), envelopeCodec.toStreamFields(dup));
        drainStreamOnce(TaskStream.RESUME);

        KnowsResumeAnalysis done = resumeService.getAnalysis(uploaded.analysisId());
        assertThat(done.getStatus()).isEqualTo(IKnowsResumeService.ST_DONE);
        assertThat(done.getReport()).contains("后端项目经历扎实");
        assertThat(taskMapper.selectById(task.taskId()).getStatus()).isEqualTo(TaskStatus.SUCCEEDED.name());
        assertThat(jdbc().queryForObject(
                "SELECT COUNT(*) FROM knows_user_memory WHERE user_id = ? AND source_id = ?",
                Long.class, owner.getUserId(), String.valueOf(uploaded.analysisId()))).isPositive();

        // 本人下载字节一致；他人越权下载拒绝
        try (ResumeDownload download = resumeService.download(uploaded.resumeId())) {
            assertThat(download.stream().readAllBytes()).isEqualTo(resumeBytes);
        }
        security.login(other);
        assertThatThrownBy(() -> resumeService.download(uploaded.resumeId()))
                .isInstanceOf(ServiceException.class);
    }

    @Test
    void transientFailureRetriesThenMarksFailedOnExhaustionAndDeletedResumeSkips() {
        LoginUser owner = userFactory.createUser(4L);
        security.login(owner);

        byte[] content = "Java 并发、JVM 调优与分布式锁项目经验。".getBytes(StandardCharsets.UTF_8);
        IKnowsResumeService.UploadResult uploaded = resumeService.upload(
                new MockMultipartFile("file", "retry.txt", "text/plain", content), "重试简历", 1L, null);
        TaskView task = taskQueue.find(ResumeAnalysisTaskPublisher.taskKey(uploaded.analysisId())).orElseThrow();

        when(chatModel.call(any(Prompt.class))).thenThrow(new RuntimeException("dashscope timeout"));

        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        drainStreamOnce(TaskStream.RESUME);
        // 重试期间分析保持 status=0（解析中）
        assertThat(resumeService.getAnalysis(uploaded.analysisId()).getStatus())
                .isEqualTo(IKnowsResumeService.ST_RUNNING);
        assertThat(taskMapper.selectById(task.taskId()).getStatus()).isEqualTo(TaskStatus.RETRY_WAIT.name());

        for (int i = 0; i < 2; i++) {
            jdbc().update("UPDATE knows_task SET next_visible_at = ? WHERE task_id = ?",
                    new Date(System.currentTimeMillis() - 1000L), task.taskId());
            assertThat(taskRecovery.recoverOnce()).isEqualTo(1);
            assertThat(outboxRelay.relayOnce()).isEqualTo(1);
            drainStreamOnce(TaskStream.RESUME);
        }

        KnowsResumeAnalysis failed = resumeService.getAnalysis(uploaded.analysisId());
        assertThat(failed.getStatus()).isEqualTo(IKnowsResumeService.ST_FAILED);
        assertThat(failed.getErrorMsg()).contains("dashscope timeout");
        assertThat(taskMapper.selectById(task.taskId()).getStatus()).isEqualTo(TaskStatus.FAILED.name());

        // 删除简历后迟到任务幂等跳过，不复活分析
        IKnowsResumeService.UploadResult toDelete = resumeService.upload(
                new MockMultipartFile("file", "del.txt", "text/plain", content), "待删简历", 1L, null);
        assertThat(outboxRelay.relayOnce()).isEqualTo(1);
        resumeService.deleteResumeById(toDelete.resumeId());
        drainStreamOnce(TaskStream.RESUME);
        assertThat(jdbc().queryForObject(
                "SELECT del_flag FROM knows_resume_analysis WHERE analysis_id = ?",
                String.class, toDelete.analysisId())).isEqualTo("2");
    }

    @Test
    void legacyResumeWithEmptyStorageProviderSupportsDualRead() throws IOException {
        LoginUser owner = userFactory.createUser(4L);
        security.login(owner);

        KnowsResume legacy = resumeFactory.createResume(owner.getUserId());
        legacy.setStorageProvider("");
        resumeMapper.updateById(legacy);

        Path legacyFile = resumeFileStorage.legacyRootPath().resolve(legacy.getFilePath()).normalize();
        Files.createDirectories(legacyFile.getParent());
        byte[] legacyBytes = "legacy local resume content".getBytes(StandardCharsets.UTF_8);
        Files.write(legacyFile, legacyBytes);

        try (ResumeDownload download = resumeService.download(legacy.getResumeId())) {
            assertThat(download.stream().readAllBytes()).isEqualTo(legacyBytes);
        } finally {
            Files.deleteIfExists(legacyFile);
        }
    }
}
