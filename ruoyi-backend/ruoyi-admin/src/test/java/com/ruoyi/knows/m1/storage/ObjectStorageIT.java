package com.ruoyi.knows.m1.storage;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.domain.KnowsResume;
import com.ruoyi.knows.mapper.KnowsKnowledgeMapper;
import com.ruoyi.knows.mapper.KnowsResumeMapper;
import com.ruoyi.knows.service.IKnowsKnowledgeService;
import com.ruoyi.knows.service.IKnowsResumeService;
import com.ruoyi.knows.storage.AsrTempObjectService;
import com.ruoyi.knows.storage.ExportObjectArchiver;
import com.ruoyi.knows.storage.LocalObjectStorage;
import com.ruoyi.knows.storage.ObjectStorage;
import com.ruoyi.knows.storage.ResumeDownload;
import com.ruoyi.knows.storage.StorageBuckets;
import com.ruoyi.knows.storage.StorageException;
import com.ruoyi.knows.storage.StoredObject;
import com.ruoyi.knows.storage.StoredObjectStream;
import com.ruoyi.knows.support.factories.SecurityTestSupport;
import com.ruoyi.knows.support.factories.TestUserFactory;
import io.minio.GetBucketLifecycleArgs;
import io.minio.MinioClient;
import io.minio.messages.LifecycleConfiguration;
import io.minio.messages.LifecycleRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L2 隔离库测试（MinIO 容器 + Local 双模式）：
 * 私有桶初始化与匿名访问拒绝、knows-asr-temp 1 天生命周期、简历/知识/导出/ASR 对象闭环与本地清理。
 */
class ObjectStorageIT extends AbstractM1StorageIT {

    @Autowired
    private ObjectStorage objectStorage;
    @Autowired
    private MinioClient minioClient;
    @Autowired
    private IKnowsResumeService resumeService;
    @Autowired
    private IKnowsKnowledgeService knowledgeService;
    @Autowired
    private KnowsResumeMapper resumeMapper;
    @Autowired
    private KnowsKnowledgeMapper knowledgeMapper;
    @Autowired
    private ExportObjectArchiver exportObjectArchiver;
    @Autowired
    private AsrTempObjectService asrTempObjectService;
    @Autowired
    private TestUserFactory userFactory;
    @Autowired
    private SecurityTestSupport security;

    @Test
    void minioBucketsArePrivateWithAsrLifecycleAndCrudWorks() throws Exception {
        assertThat(objectStorage.provider()).isEqualTo("minio");

        byte[] payload = "minio private object payload".getBytes(StandardCharsets.UTF_8);
        String key = "resume/1/2026/12/26/private-check.txt";
        StoredObject stored = objectStorage.put(StorageBuckets.RESUME, key,
                new ByteArrayInputStream(payload), payload.length, "text/plain", Map.of("ext", "txt"));
        assertThat(stored.size()).isEqualTo(payload.length);
        assertThat(objectStorage.exists(StorageBuckets.RESUME, key)).isTrue();
        assertThat(objectStorage.stat(StorageBuckets.RESUME, key).size()).isEqualTo(payload.length);

        try (StoredObjectStream stream = objectStorage.open(StorageBuckets.RESUME, key)) {
            assertThat(stream.stream().readAllBytes()).isEqualTo(payload);
        }

        // 匿名直连私有桶对象必须被拒绝（403）
        HttpRequest anonReq = HttpRequest.newBuilder()
                .uri(URI.create(minioEndpoint() + "/" + StorageBuckets.RESUME + "/" + key))
                .GET().build();
        HttpResponse<Void> anonResp = HttpClient.newHttpClient()
                .send(anonReq, HttpResponse.BodyHandlers.discarding());
        assertThat(anonResp.statusCode()).isIn(403, 404);

        objectStorage.delete(StorageBuckets.RESUME, key);
        assertThat(objectStorage.exists(StorageBuckets.RESUME, key)).isFalse();

        // 校验 knows-asr-temp 1 天生命周期规则生效
        LifecycleConfiguration lifecycle = minioClient.getBucketLifecycle(
                GetBucketLifecycleArgs.builder().bucket(StorageBuckets.ASR_TEMP).build());
        assertThat(lifecycle).isNotNull();
        List<LifecycleRule> rules = lifecycle.rules();
        assertThat(rules).isNotEmpty();
        assertThat(rules).anyMatch(r -> r.expiration() != null
                && Integer.valueOf(StorageBuckets.ASR_TEMP_EXPIRY_DAYS).equals(r.expiration().days()));
    }

    @Test
    void resumeKnowledgeExportAndAsrObjectFlowsWorkEndToEnd() throws IOException {
        LoginUser admin = userFactory.createUser(1L);
        security.login(admin);

        // 简历上传 -> MinIO 存储 -> 流式下载一致 -> 删除简历清理对象
        byte[] resumeBytes = "Java 架构师简历：分布式消息队列、对象存储与高可用设计。".getBytes(StandardCharsets.UTF_8);
        IKnowsResumeService.UploadResult uploaded = resumeService.upload(
                new MockMultipartFile("file", "arch.txt", "text/plain", resumeBytes), "架构简历", 1L, null);
        KnowsResume resume = resumeMapper.selectById(uploaded.resumeId());
        assertThat(resume.getStorageProvider()).isEqualTo("minio");
        assertThat(objectStorage.exists(StorageBuckets.RESUME, resume.getFilePath())).isTrue();
        try (ResumeDownload download = resumeService.download(uploaded.resumeId())) {
            assertThat(download.stream().readAllBytes()).isEqualTo(resumeBytes);
        }
        resumeService.deleteResumeById(uploaded.resumeId());
        assertThat(objectStorage.exists(StorageBuckets.RESUME, resume.getFilePath())).isFalse();

        // 知识上传写入 source 元数据且对象落库
        byte[] knowledgeBytes = "Spring Boot 3 与 Redis Streams 消费者组原理详解。".getBytes(StandardCharsets.UTF_8);
        int chunks = knowledgeService.upload(
                new MockMultipartFile("file", "streams.md", "text/markdown", knowledgeBytes),
                "java,redis", "it-test", "1", 1L);
        assertThat(chunks).isPositive();
        List<KnowsKnowledge> savedChunks = knowledgeMapper.selectList(null);
        assertThat(savedChunks).isNotEmpty();
        KnowsKnowledge chunk = savedChunks.get(0);
        assertThat(chunk.getSourceStorageProvider()).isEqualTo("minio");
        assertThat(chunk.getSourceObjectKey()).isNotBlank();
        assertThat(objectStorage.exists(StorageBuckets.KNOWLEDGE_SRC, chunk.getSourceObjectKey())).isTrue();

        // 导出归档开关关闭时不写入，开启后按确定性 key 覆盖
        byte[] docx1 = "docx-v1".getBytes(StandardCharsets.UTF_8);
        byte[] docx2 = "docx-v2-updated".getBytes(StandardCharsets.UTF_8);
        exportObjectArchiver.setEnabled(false);
        assertThat(exportObjectArchiver.archiveIfEnabled(admin.getUserId(), "sess-exp-1", docx1)).isEmpty();
        exportObjectArchiver.setEnabled(true);
        StoredObject first = exportObjectArchiver.archiveIfEnabled(admin.getUserId(), "sess-exp-1", docx1).orElseThrow();
        StoredObject second = exportObjectArchiver.archiveIfEnabled(admin.getUserId(), "sess-exp-1", docx2).orElseThrow();
        assertThat(second.key()).isEqualTo(first.key());
        try (StoredObjectStream stream = objectStorage.open(StorageBuckets.EXPORT, second.key())) {
            assertThat(stream.stream().readAllBytes()).isEqualTo(docx2);
        }

        // ASR 临时对象 prepare + cleanup 双清理（对象 + 本地 tmp 文件全删）
        byte[] wav = buildValidWav();
        AsrTempObjectService.PreparedAsrTemp handle = asrTempObjectService.prepare(wav);
        assertThat(handle.localFile()).exists();
        assertThat(objectStorage.exists(StorageBuckets.ASR_TEMP, handle.objectKey())).isTrue();
        asrTempObjectService.cleanup(handle);
        assertThat(handle.localFile()).doesNotExist();
        assertThat(objectStorage.exists(StorageBuckets.ASR_TEMP, handle.objectKey())).isFalse();
    }

    @Test
    void localStorageRejectsTraversalAndCleansExpiredAsrFiles(@TempDir Path tempDir) throws IOException {
        LocalObjectStorage local = new LocalObjectStorage(tempDir);
        assertThatThrownBy(() -> local.exists(StorageBuckets.RESUME, "../escape.txt"))
                .isInstanceOf(StorageException.class);

        AsrTempObjectService localAsr = new AsrTempObjectService(local);
        AsrTempObjectService.PreparedAsrTemp temp = localAsr.prepare(buildValidWav());
        Path file = temp.localFile().toPath();
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minusSeconds(7200)));

        int cleaned = localAsr.cleanExpiredLocalLegacy();
        assertThat(cleaned).isGreaterThanOrEqualTo(1);
        assertThat(Files.exists(file)).isFalse();
    }

    private static byte[] buildValidWav() {
        int dataBytes = 3200;
        ByteBuffer buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(36 + dataBytes);
        buf.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        buf.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(16);
        buf.putShort((short) 1);
        buf.putShort((short) 1);
        buf.putInt(16000);
        buf.putInt(32000);
        buf.putShort((short) 2);
        buf.putShort((short) 16);
        buf.put("data".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(dataBytes);
        return buf.array();
    }
}
