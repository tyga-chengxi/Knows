package com.ruoyi.knows.storage;

import cn.hutool.core.util.IdUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.stream.Stream;

/**
 * ASR 临时音频对象服务：校验 16k/单声道/16bit WAV → 写 knows-asr-temp 私有桶
 * （键格式 asr/{yyyy}/{MM}/{dd}/{uuid}.wav，MinIO 1 天生命周期兜底）→ 准备本地 File 供 SDK 调用
 * （local 模式直接复用本地对象文件；minio 模式落 java.io.tmpdir/knows-asr/{uuid}.wav）；
 * 调用方在 finally 中双清理。
 */
@Component
public class AsrTempObjectService {

    private static final Logger log = LoggerFactory.getLogger(AsrTempObjectService.class);
    private static final DateTimeFormatter DATE_DIR = DateTimeFormatter.ofPattern("yyyy/MM/dd");
    private static final String TMP_DIR = "knows-asr";
    private static final long KEEP_MILLIS = 60L * 60 * 1000;

    private final ObjectStorage objectStorage;

    public AsrTempObjectService(ObjectStorage objectStorage) {
        this.objectStorage = objectStorage;
    }

    public PreparedAsrTemp prepare(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("音频文件为空，请重新录音");
        }
        try {
            return prepare(file.getBytes());
        } catch (IOException e) {
            throw new StorageException("音频文件读取失败", e);
        }
    }

    public PreparedAsrTemp prepare(byte[] content) {
        FileSignatureValidator.validateWav(content);
        String uuid = IdUtil.fastSimpleUUID();
        String key = buildKey(uuid);
        StoredObject stored = objectStorage.put(StorageBuckets.ASR_TEMP, key,
                new ByteArrayInputStream(content), content.length, "audio/wav", Map.of("ext", "wav"));

        if (objectStorage instanceof LocalObjectStorage localStorage) {
            File localObjFile = localStorage.resolveObjectPath(StorageBuckets.ASR_TEMP, stored.key()).toFile();
            return new PreparedAsrTemp(localObjFile, StorageBuckets.ASR_TEMP, stored.key(), false);
        }

        Path local = null;
        try {
            Path dir = Paths.get(System.getProperty("java.io.tmpdir"), TMP_DIR);
            Files.createDirectories(dir);
            local = dir.resolve(uuid + ".wav");
            Files.write(local, content);
            return new PreparedAsrTemp(local.toFile(), StorageBuckets.ASR_TEMP, stored.key(), true);
        } catch (IOException | RuntimeException e) {
            try {
                objectStorage.delete(StorageBuckets.ASR_TEMP, stored.key());
            } catch (RuntimeException deleteError) {
                log.warn("ASR 临时对象补偿删除失败 key={}: {}", stored.key(), deleteError.getMessage());
            }
            if (local != null) {
                try {
                    Files.deleteIfExists(local);
                } catch (IOException ignored) {
                    // 忽略本地清理失败
                }
            }
            if (e instanceof StorageException se) {
                throw se;
            }
            throw new StorageException("临时音频文件写入失败", e);
        }
    }

    /** finally 双清理：对象存储临时对象 + 本地临时文件，单边失败不影响另一边 */
    public void cleanup(PreparedAsrTemp handle) {
        if (handle == null) {
            return;
        }
        String bucket = handle.bucket() == null ? StorageBuckets.ASR_TEMP : handle.bucket();
        try {
            objectStorage.delete(bucket, handle.objectKey());
        } catch (RuntimeException e) {
            log.warn("ASR 临时对象删除失败，待桶生命周期兜底 key={}: {}", handle.objectKey(), e.getMessage());
        }
        File local = handle.localFile();
        if (local != null && local.exists() && !local.delete()) {
            log.warn("临时音频文件删除失败，待清理任务兜底: {}", local.getAbsolutePath());
        }
    }

    /**
     * 清理过期（>1 小时）本地临时音频：
     * 1) 旧版系统临时目录 java.io.tmpdir/knows-asr；
     * 2) local 存储模式下 knows-asr-temp 桶目录（MinIO 模式由桶 1 天生命周期兜底）。
     */
    public int cleanExpiredLocalLegacy() {
        long cutoff = System.currentTimeMillis() - KEEP_MILLIS;
        int deleted = deleteExpiredInTree(Paths.get(System.getProperty("java.io.tmpdir"), TMP_DIR), cutoff);
        if (objectStorage instanceof LocalObjectStorage localStorage) {
            deleted += deleteExpiredInTree(localStorage.root().resolve(StorageBuckets.ASR_TEMP), cutoff);
        }
        return deleted;
    }

    public static String buildKey(String uuid) {
        String id = (uuid == null || uuid.isBlank()) ? IdUtil.fastSimpleUUID() : uuid.trim();
        return "asr/" + LocalDate.now().format(DATE_DIR) + "/" + id + ".wav";
    }

    private int deleteExpiredInTree(Path rootDir, long cutoffMillis) {
        if (rootDir == null || !Files.isDirectory(rootDir)) {
            return 0;
        }
        int deleted = 0;
        try (Stream<Path> walk = Files.walk(rootDir)) {
            for (Path path : walk.filter(Files::isRegularFile).toList()) {
                try {
                    if (Files.getLastModifiedTime(path).toMillis() < cutoffMillis) {
                        if (Files.deleteIfExists(path)) {
                            deleted++;
                        }
                    }
                } catch (IOException e) {
                    log.warn("过期临时音频删除失败: {}", path);
                }
            }
        } catch (IOException e) {
            log.warn("扫描过期临时音频目录失败 {}: {}", rootDir, e.getMessage());
        }
        return deleted;
    }

    public record PreparedAsrTemp(File localFile, String bucket, String objectKey, boolean separateTempFile) {

        public File file() {
            return localFile;
        }
    }
}
