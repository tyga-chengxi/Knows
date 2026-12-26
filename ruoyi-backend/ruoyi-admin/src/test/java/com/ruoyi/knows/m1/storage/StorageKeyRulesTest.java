package com.ruoyi.knows.m1.storage;

import com.ruoyi.knows.storage.AsrTempObjectService;
import com.ruoyi.knows.storage.ExportObjectArchiver;
import com.ruoyi.knows.storage.KnowledgeSourceStorage;
import com.ruoyi.knows.storage.LocalObjectStorage;
import com.ruoyi.knows.storage.ResumeFileStorage;
import com.ruoyi.knows.storage.StorageBuckets;
import com.ruoyi.knows.storage.StorageException;
import com.ruoyi.knows.storage.StoredObject;
import com.ruoyi.knows.storage.StoredObjectStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L1 零库单测：四桶常量、业务对象键规则、路径穿越防护与本地存储根目录规范化。
 */
class StorageKeyRulesTest {

    @Test
    void storageBucketsDeclaresAllFourPrivateBucketsAndRejectsUnknown() {
        assertThat(StorageBuckets.ALL).containsExactly(
                "knows-resume", "knows-knowledge-src", "knows-export", "knows-asr-temp");
        assertThat(StorageBuckets.ASR_TEMP_EXPIRY_DAYS).isEqualTo(1);
        for (String bucket : StorageBuckets.ALL) {
            assertThat(StorageBuckets.contains(bucket)).isTrue();
            assertThat(StorageBuckets.requireKnown(bucket)).isEqualTo(bucket);
        }
        assertThat(StorageBuckets.contains("public-bucket")).isFalse();
        assertThatThrownBy(() -> StorageBuckets.requireKnown("public-bucket"))
                .isInstanceOf(StorageException.class);
    }

    @Test
    void businessKeyGeneratorsFollowExpectedFormatAndValidateInputs() {
        String resumeKey = ResumeFileStorage.buildKey(42L, ".PDF");
        assertThat(resumeKey).matches("^resume/42/\\d{4}/\\d{2}/\\d{2}/[a-f0-9]{32}\\.pdf$");
        assertThatThrownBy(() -> ResumeFileStorage.buildKey(0L, "pdf"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ResumeFileStorage.buildKey(42L, "exe"))
                .isInstanceOf(IllegalArgumentException.class);

        String knowledgeKey = KnowledgeSourceStorage.buildKey("md");
        assertThat(knowledgeKey).matches("^knowledge/\\d{4}/\\d{2}/\\d{2}/[a-f0-9]{32}\\.md$");
        assertThatThrownBy(() -> KnowledgeSourceStorage.buildKey("zip"))
                .isInstanceOf(IllegalArgumentException.class);

        String exportKey = ExportObjectArchiver.buildKey(7L, "sess-abc-123");
        assertThat(exportKey).isEqualTo("export/7/sess-abc-123/interview.docx");
        assertThat(ExportObjectArchiver.buildKey(7L, "sess-abc-123")).isEqualTo(exportKey);
        assertThatThrownBy(() -> ExportObjectArchiver.buildKey(7L, "  "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ExportObjectArchiver.buildKey(7L, ".."))
                .isInstanceOf(IllegalArgumentException.class);

        String asrKey = AsrTempObjectService.buildKey("abc123");
        assertThat(asrKey).matches("^asr/\\d{4}/\\d{2}/\\d{2}/abc123\\.wav$");
    }

    @Test
    void localObjectStorageRejectsPathTraversalAndAbsoluteKeys(@TempDir Path tempDir) {
        LocalObjectStorage storage = new LocalObjectStorage(tempDir.resolve("nested/../storage"));
        assertThat(storage.root()).isEqualTo(tempDir.resolve("storage").toAbsolutePath().normalize());

        for (String badKey : new String[]{
                "", "   ", "../escape.txt", "resume/../../etc/passwd", "/etc/passwd",
                "C:/secret.txt", "resume/dir/", "resume/./a.txt", "resume/a\0b.txt"
        }) {
            assertThatThrownBy(() -> LocalObjectStorage.requireSafeKey(badKey))
                    .as("bad key: %s", badKey)
                    .isInstanceOf(StorageException.class);
            assertThatThrownBy(() -> storage.exists(StorageBuckets.RESUME, badKey))
                    .isInstanceOf(StorageException.class);
        }
    }

    @Test
    void localObjectStoragePutOpenStatDeleteRoundTrip(@TempDir Path tempDir) throws IOException {
        LocalObjectStorage storage = new LocalObjectStorage(tempDir);
        byte[] data = "hello knows object storage".getBytes(StandardCharsets.UTF_8);
        String key = "resume/1/2026/12/26/sample.txt";

        StoredObject stored = storage.put(StorageBuckets.RESUME, key,
                new ByteArrayInputStream(data), data.length, "text/plain", Map.of("ext", "txt"));
        assertThat(stored.provider()).isEqualTo("local");
        assertThat(stored.size()).isEqualTo(data.length);
        assertThat(storage.exists(StorageBuckets.RESUME, key)).isTrue();
        assertThat(storage.stat(StorageBuckets.RESUME, key).size()).isEqualTo(data.length);

        try (StoredObjectStream stream = storage.open(StorageBuckets.RESUME, key)) {
            assertThat(stream.stream().readAllBytes()).isEqualTo(data);
        }

        storage.delete(StorageBuckets.RESUME, key);
        assertThat(storage.exists(StorageBuckets.RESUME, key)).isFalse();
    }
}
