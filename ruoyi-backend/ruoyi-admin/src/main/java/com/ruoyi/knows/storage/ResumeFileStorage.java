package com.ruoyi.knows.storage;

import cn.hutool.core.util.IdUtil;
import com.ruoyi.knows.domain.KnowsResume;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

/**
 * 简历原文件存储门面：新文件统一走对象存储（knows-resume 私有桶，键格式 resume/{userId}/{yyyy}/{MM}/{dd}/{uuid}.{ext}），
 * 历史 storage_provider='' 行保持本地旧目录可读（双读兼容，不做数据回填）。
 */
@Component
public class ResumeFileStorage {

    private static final Logger log = LoggerFactory.getLogger(ResumeFileStorage.class);
    private static final DateTimeFormatter DATE_DIR = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final ObjectStorage objectStorage;

    /** 旧版本地存储根目录（历史 storage_provider='' 行读取/删除用） */
    @Value("${knows.resume.storePath:${user.home}/knows-resume}")
    private String legacyRoot;

    public ResumeFileStorage(ObjectStorage objectStorage) {
        this.objectStorage = objectStorage;
    }

    public String provider() {
        return objectStorage.provider();
    }

    /** 校验简历魔数与扩展名一致性 */
    public void validate(byte[] content, String ext) {
        FileSignatureValidator.validateResume(content, ext);
    }

    /** 校验简历上传文件并返回字节数组 */
    public byte[] validate(MultipartFile file, String ext) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("请选择要上传的简历文件");
        }
        try {
            byte[] content = file.getBytes();
            FileSignatureValidator.validateResume(content, ext);
            return content;
        } catch (IOException e) {
            throw new StorageException("简历原文件读取失败", e);
        }
    }

    /** 上传字节落对象存储，返回对象键与提供者 */
    public StoredObject store(Long userId, byte[] content, String ext, String contentType) {
        if (content == null) {
            throw new StorageException("简历原文件内容不能为空");
        }
        String key = buildKey(userId, ext);
        String ct = (contentType == null || contentType.isBlank()) ? contentTypeOf(ext) : contentType;
        return objectStorage.put(StorageBuckets.RESUME, key,
                new ByteArrayInputStream(content), content.length,
                ct, Map.of("ext", requireSupportedExt(ext)));
    }

    public StoredObject store(Long userId, MultipartFile file, String ext) {
        if (file == null || file.isEmpty()) {
            throw new StorageException("简历原文件不能为空");
        }
        try {
            return store(userId, file.getBytes(), ext, file.getContentType());
        } catch (IOException e) {
            throw new StorageException("简历原文件读取失败", e);
        }
    }

    public ResumeDownload open(KnowsResume resume) {
        String ext = resume != null && resume.getFileType() != null && !resume.getFileType().isBlank()
                ? resume.getFileType() : "pdf";
        String name = (resume == null || resume.getResumeName() == null ? "resume" : resume.getResumeName())
                + "." + ext;
        return open(resume == null ? null : resume.getStorageProvider(),
                resume == null ? null : resume.getFilePath(), name);
    }

    /** 按存储提供者与对象键打开下载流；provider 为空表示历史本地文件（旧目录优先，其次对象存储双读） */
    public ResumeDownload open(String provider, String filePath, String downloadName) {
        if (filePath == null || filePath.isBlank()) {
            throw new StorageException("简历原文件不存在，可能已被清理");
        }
        if (provider == null || provider.isBlank()) {
            Path legacy = legacyTarget(filePath);
            if (legacy != null && Files.isRegularFile(legacy)) {
                try {
                    return new ResumeDownload(Files.newInputStream(legacy), Files.size(legacy),
                            resolveContentType(null, downloadName), downloadName);
                } catch (IOException e) {
                    throw new StorageException("简历原文件读取失败", e);
                }
            }
            try {
                StoredObjectStream stored = objectStorage.open(StorageBuckets.RESUME, filePath);
                return new ResumeDownload(stored.stream(), stored.size(),
                        resolveContentType(stored.contentType(), downloadName), downloadName);
            } catch (StorageException e) {
                throw new StorageException("简历原文件不存在，可能已被清理", e);
            }
        }
        try {
            StoredObjectStream stored = objectStorage.open(StorageBuckets.RESUME, filePath);
            return new ResumeDownload(stored.stream(), stored.size(),
                    resolveContentType(stored.contentType(), downloadName), downloadName);
        } catch (StorageException e) {
            throw new StorageException("简历原文件不存在，可能已被清理", e);
        }
    }

    public void delete(String provider, String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return;
        }
        if (provider == null || provider.isBlank()) {
            Path legacy = legacyTarget(filePath);
            if (legacy != null) {
                try {
                    Files.deleteIfExists(legacy);
                } catch (IOException e) {
                    log.warn("历史简历原文件删除失败: {}", e.getMessage());
                }
            }
        }
        try {
            objectStorage.delete(StorageBuckets.RESUME, filePath);
        } catch (RuntimeException e) {
            log.warn("简历原文件对象删除失败: {}", e.getMessage());
        }
    }

    public boolean exists(String provider, String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return false;
        }
        if (provider == null || provider.isBlank()) {
            Path legacy = legacyTarget(filePath);
            if (legacy != null && Files.isRegularFile(legacy)) {
                return true;
            }
        }
        try {
            return objectStorage.exists(StorageBuckets.RESUME, filePath);
        } catch (RuntimeException e) {
            return false;
        }
    }

    public Path legacyRootPath() {
        return Paths.get(legacyRoot == null || legacyRoot.isBlank() ? "knows-resume" : legacyRoot)
                .toAbsolutePath().normalize();
    }

    public static String buildKey(Long userId, String ext) {
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("用户 ID 不合法");
        }
        String safeExt = requireSupportedExt(ext);
        return "resume/" + userId + "/" + LocalDate.now().format(DATE_DIR) + "/"
                + IdUtil.fastSimpleUUID() + "." + safeExt;
    }

    private Path legacyTarget(String filePath) {
        try {
            Path root = legacyRootPath();
            Path target = root.resolve(filePath).normalize();
            return target.startsWith(root) ? target : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String requireSupportedExt(String ext) {
        String safe = ext == null ? "" : ext.trim().toLowerCase(Locale.ROOT);
        if (safe.startsWith(".")) {
            safe = safe.substring(1);
        }
        if (!FileSignatureValidator.isSupportedDocumentExtension(safe)) {
            throw new IllegalArgumentException("简历仅支持 pdf/docx/txt/md 格式");
        }
        return safe;
    }

    private static String resolveContentType(String storedContentType, String downloadName) {
        if (storedContentType != null && !storedContentType.isBlank()
                && !"application/octet-stream".equalsIgnoreCase(storedContentType)) {
            return storedContentType;
        }
        if (downloadName != null && downloadName.contains(".")) {
            return contentTypeOf(downloadName.substring(downloadName.lastIndexOf('.') + 1));
        }
        return "application/octet-stream";
    }

    private static String contentTypeOf(String ext) {
        String safe = ext == null ? "" : ext.trim().toLowerCase(Locale.ROOT);
        return switch (safe) {
            case "pdf" -> "application/pdf";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "txt" -> "text/plain";
            case "md" -> "text/markdown";
            default -> "application/octet-stream";
        };
    }
}
