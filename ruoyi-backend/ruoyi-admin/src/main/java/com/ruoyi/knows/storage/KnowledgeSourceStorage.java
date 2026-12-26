package com.ruoyi.knows.storage;

import cn.hutool.core.util.IdUtil;
import com.ruoyi.knows.domain.KnowsKnowledge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;

/**
 * 知识库原文存储：上传原文落 knows-knowledge-src 私有桶（键格式 knowledge/{yyyy}/{MM}/{dd}/{uuid}.{ext}）
 * 并回填元数据引用；入库失败时按引用补偿删除（删除幂等、失败只告警）。
 */
@Component
public class KnowledgeSourceStorage {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeSourceStorage.class);
    private static final DateTimeFormatter DATE_DIR = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final ObjectStorage objectStorage;

    public KnowledgeSourceStorage(ObjectStorage objectStorage) {
        this.objectStorage = objectStorage;
    }

    /** 校验上传文件魔数并读取字节（落对象与解析前调用） */
    public ValidatedSource validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("上传文件不能为空");
        }
        String fileName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        String ext = extractExt(fileName);
        final byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new StorageException("上传文件读取失败", e);
        }
        FileSignatureValidator.validateKnowledge(content, ext);
        return new ValidatedSource(content, fileName, ext);
    }

    public KnowledgeSourceRef store(byte[] content, String originalFileName, String ext) {
        if (content == null) {
            throw new StorageException("知识原文内容不能为空");
        }
        String safeExt = requireSupportedExt(ext, originalFileName);
        String fileName = normalizeFileName(originalFileName, safeExt);
        String hash = sha256(content);
        String key = buildKey(safeExt);
        StoredObject stored = objectStorage.put(StorageBuckets.KNOWLEDGE_SRC, key,
                new ByteArrayInputStream(content), content.length,
                contentTypeOf(safeExt), Map.of("sha256", hash, "fileName", fileName));
        return new KnowledgeSourceRef(stored.provider(), stored.key(), fileName, safeExt,
                content.length, hash);
    }

    public KnowledgeSourceRef store(MultipartFile file, String ext) {
        if (file == null || file.isEmpty()) {
            throw new StorageException("知识原文文件不能为空");
        }
        try {
            return store(file.getBytes(), file.getOriginalFilename(), ext);
        } catch (IOException e) {
            throw new StorageException("知识原文读取失败", e);
        }
    }

    /** 将原文对象引用字段回填到知识分片实体 */
    public void applyMetadata(KnowsKnowledge record, KnowledgeSourceRef ref) {
        if (record == null || ref == null) {
            return;
        }
        record.setSourceObjectKey(ref.objectKey());
        record.setSourceFileName(ref.fileName());
        record.setSourceFileType(ref.fileType());
        record.setSourceFileSize(ref.fileSize());
        record.setSourceFileHash(ref.fileHash());
        record.setSourceStorageProvider(ref.storageProvider());
    }

    public StoredObjectStream open(KnowledgeSourceRef ref) {
        if (ref == null || ref.objectKey() == null || ref.objectKey().isBlank()) {
            throw new StorageException("知识原文对象不存在");
        }
        return objectStorage.open(StorageBuckets.KNOWLEDGE_SRC, ref.objectKey());
    }

    /** 补偿/回收删除：对象不存在幂等，不向上抛异常 */
    public void deleteQuietly(KnowledgeSourceRef ref) {
        if (ref == null || ref.objectKey() == null || ref.objectKey().isBlank()) {
            return;
        }
        deleteQuietly(ref.storageProvider(), ref.objectKey());
    }

    public void deleteQuietly(String provider, String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            return;
        }
        try {
            objectStorage.delete(StorageBuckets.KNOWLEDGE_SRC, objectKey);
        } catch (RuntimeException e) {
            log.warn("知识原文对象删除失败 key={}: {}", objectKey, e.getMessage());
        }
    }

    public static String buildKey(String ext) {
        String safeExt = requireSupportedExt(ext, null);
        return "knowledge/" + LocalDate.now().format(DATE_DIR) + "/" + IdUtil.fastSimpleUUID() + "." + safeExt;
    }

    public static String sha256(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private static String extractExt(String fileName) {
        if (fileName == null || !fileName.contains(".")) {
            return "";
        }
        return fileName.substring(fileName.lastIndexOf('.') + 1).trim().toLowerCase(Locale.ROOT);
    }

    private static String requireSupportedExt(String ext, String fileName) {
        String value = (ext == null || ext.isBlank()) ? extractExt(fileName) : ext.trim().toLowerCase(Locale.ROOT);
        if (value.startsWith(".")) {
            value = value.substring(1);
        }
        if (!FileSignatureValidator.isSupportedDocumentExtension(value)) {
            throw new IllegalArgumentException("仅支持 pdf/docx/txt/md 格式");
        }
        return value;
    }

    private static String normalizeFileName(String fileName, String ext) {
        String name = fileName == null ? "" : fileName.trim();
        if (name.isEmpty()) {
            return "knowledge." + ext;
        }
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        return name.length() > 255 ? name.substring(0, 255) : name;
    }

    private static String contentTypeOf(String ext) {
        return switch (ext) {
            case "pdf" -> "application/pdf";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "txt" -> "text/plain";
            case "md" -> "text/markdown";
            default -> "application/octet-stream";
        };
    }

    /** 校验通过的知识上传原文字节与元信息 */
    public record ValidatedSource(byte[] content, String fileName, String ext) {
    }
}
