package com.ruoyi.knows.storage;

import com.ruoyi.knows.utils.AudioValidator;
import com.ruoyi.knows.utils.DocumentParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 上传文件魔数/结构校验（纯静态、零容器依赖，L1 可测）。PDF 校验 {@code %PDF-}；DOCX 解析 ZIP 中央目录
 * 确认 {@code [Content_Types].xml} 与 {@code word/document.xml} 并限制条目/解压声明大小；TXT/MD 拒绝 NUL 与异常控制字符；
 * WAV 复用 {@link AudioValidator}。失败抛 {@link IllegalArgumentException}，消息可直接作提示。
 */
public final class FileSignatureValidator {

    /** 文档类（简历/知识原文）大小上限，与既有上传限制一致（10MB） */
    public static final long MAX_DOCUMENT_SIZE = DocumentParser.MAX_FILE_SIZE;
    /** 音频大小上限 5MB（与 AudioValidator 一致） */
    public static final long MAX_AUDIO_SIZE = 5L * 1024 * 1024;
    /** DOCX 中央目录最大条目数 */
    public static final int MAX_DOCX_ENTRIES = 512;
    /** DOCX 单个条目解压声明大小上限 */
    public static final long MAX_DOCX_ENTRY_BYTES = 32L * 1024 * 1024;
    /** DOCX 全部条目解压声明大小上限（防 zip bomb） */
    public static final long MAX_DOCX_UNCOMPRESSED_BYTES = 64L * 1024 * 1024;
    /** 文本控制字符/U+FFFD 替换符占比上限 */
    public static final double MAX_TEXT_ABNORMAL_RATIO = 0.05d;

    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ZIP_LOCAL_MAGIC = {0x50, 0x4B, 0x03, 0x04};
    private static final byte[][] DOCX_REQUIRED_ENTRIES = {
            "[Content_Types].xml".getBytes(StandardCharsets.UTF_8),
            "word/document.xml".getBytes(StandardCharsets.UTF_8)
    };
    private static final long EOCD_SIGNATURE = 0x06054b50L;
    private static final long CENTRAL_DIR_SIGNATURE = 0x02014b50L;
    private static final int EOCD_MIN_LENGTH = 22;
    private static final int MAX_ZIP_COMMENT = 0xFFFF;

    private FileSignatureValidator() {
    }

    /** 是否属于支持的文档扩展名（pdf/docx/txt/md） */
    public static boolean isSupportedDocumentExtension(String ext) {
        String normalized = normalizeExtension(ext);
        return "pdf".equals(normalized) || "docx".equals(normalized)
                || "txt".equals(normalized) || "md".equals(normalized);
    }

    /** 校验简历上传文件内容（扩展名与魔数必须一致） */
    public static void validateResume(byte[] content, String ext) {
        validateDocument(content, ext, "简历仅支持 pdf/docx/txt/md 格式");
    }

    /** 校验简历上传文件内容（流式读取，调用方负责关闭流） */
    public static void validateResume(InputStream in, long size, String ext) throws IOException {
        byte[] content = readLimited(in, size, MAX_DOCUMENT_SIZE, "文件大小不能超过10MB");
        validateDocument(content, ext, "简历仅支持 pdf/docx/txt/md 格式");
    }

    /** 校验知识库原文上传文件内容 */
    public static void validateKnowledge(byte[] content, String ext) {
        validateDocument(content, ext, "仅支持 pdf/docx/txt/md 格式");
    }

    /** 校验知识库原文上传文件内容（流式读取，调用方负责关闭流） */
    public static void validateKnowledge(InputStream in, long size, String ext) throws IOException {
        byte[] content = readLimited(in, size, MAX_DOCUMENT_SIZE, "文件大小不能超过10MB");
        validateDocument(content, ext, "仅支持 pdf/docx/txt/md 格式");
    }

    /** 校验 ASR 上传 WAV（复用 AudioValidator 规则） */
    public static void validateWav(byte[] content) {
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("音频文件为空，请重新录音");
        }
        if (content.length > MAX_AUDIO_SIZE) {
            throw new IllegalArgumentException("音频大小超过5MB");
        }
        try {
            AudioValidator.ValidationResult result = AudioValidator.validate(
                    content.length, new ByteArrayInputStream(content));
            if (!result.isValid) {
                throw new IllegalArgumentException(result.errorMsg);
            }
        } catch (IOException e) {
            throw new IllegalArgumentException("音频格式校验失败", e);
        }
    }

    /** 校验 ASR 上传 WAV（流式读取，调用方负责关闭流） */
    public static void validateWav(InputStream in, long size) throws IOException {
        byte[] content = readLimited(in, size, MAX_AUDIO_SIZE, "音频大小超过5MB");
        validateWav(content);
    }

    private static void validateDocument(byte[] content, String ext, String unsupportedMessage) {
        String normalized = normalizeExtension(ext);
        if (!"pdf".equals(normalized) && !"docx".equals(normalized)
                && !"txt".equals(normalized) && !"md".equals(normalized)) {
            throw new IllegalArgumentException(unsupportedMessage);
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("上传文件解析失败：文件为空");
        }
        if (content.length > MAX_DOCUMENT_SIZE) {
            throw new IllegalArgumentException("文件大小不能超过10MB");
        }
        switch (normalized) {
            case "pdf" -> validatePdf(content);
            case "docx" -> validateDocx(content);
            case "txt", "md" -> validateText(content);
            default -> throw new IllegalArgumentException(unsupportedMessage);
        }
    }

    private static String normalizeExtension(String ext) {
        if (ext == null) {
            return "";
        }
        String normalized = ext.trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith(".")) {
            normalized = normalized.substring(1);
        }
        return normalized;
    }

    private static void validatePdf(byte[] content) {
        if (content.length < PDF_MAGIC.length || !startsWith(content, PDF_MAGIC, 0)) {
            throw new IllegalArgumentException("上传文件解析失败：PDF 文件头不合法");
        }
    }

    private static void validateDocx(byte[] content) {
        if (content.length < EOCD_MIN_LENGTH || !startsWith(content, ZIP_LOCAL_MAGIC, 0)) {
            throw new IllegalArgumentException("上传文件解析失败：DOCX 文件头不合法");
        }
        Set<String> entryNames = readDocxCentralDirectory(content);
        for (byte[] required : DOCX_REQUIRED_ENTRIES) {
            String name = new String(required, StandardCharsets.UTF_8);
            if (!entryNames.contains(name)) {
                throw new IllegalArgumentException("上传文件解析失败：DOCX 缺少必要文档结构");
            }
        }
    }

    /** 解析 ZIP 中央目录（不解压条目）：校验 EOCD/目录边界、条目数与解压声明大小上限，返回条目名集合。 */
    private static Set<String> readDocxCentralDirectory(byte[] content) {
        int eocdPos = findEndOfCentralDirectory(content);
        if (eocdPos < 0) {
            throw new IllegalArgumentException("上传文件解析失败：DOCX 结构不完整");
        }
        int diskNo = readU16(content, eocdPos + 4);
        int centralDirDiskNo = readU16(content, eocdPos + 6);
        int entriesOnDisk = readU16(content, eocdPos + 8);
        int totalEntries = readU16(content, eocdPos + 10);
        long centralDirSize = readU32(content, eocdPos + 12);
        long centralDirOffset = readU32(content, eocdPos + 16);
        if (diskNo != 0 || centralDirDiskNo != 0 || entriesOnDisk != totalEntries) {
            throw new IllegalArgumentException("上传文件解析失败：DOCX 不支持分卷结构");
        }
        if (totalEntries <= 0 || totalEntries == 0xFFFF
                || centralDirSize == 0xFFFFFFFFL || centralDirOffset == 0xFFFFFFFFL) {
            throw new IllegalArgumentException("上传文件解析失败：DOCX 结构不合法");
        }
        if (totalEntries > MAX_DOCX_ENTRIES) {
            throw new IllegalArgumentException("上传文件解析失败：DOCX 条目过多");
        }
        if (centralDirOffset < 0 || centralDirSize <= 0
                || centralDirOffset + centralDirSize > eocdPos) {
            throw new IllegalArgumentException("上传文件解析失败：DOCX 中央目录越界");
        }
        Set<String> names = new HashSet<>();
        long totalUncompressed = 0L;
        int pos = (int) centralDirOffset;
        int end = (int) (centralDirOffset + centralDirSize);
        for (int i = 0; i < totalEntries; i++) {
            if (pos + 46 > end || readU32(content, pos) != CENTRAL_DIR_SIGNATURE) {
                throw new IllegalArgumentException("上传文件解析失败：DOCX 中央目录损坏");
            }
            long compressedSize = readU32(content, pos + 20);
            long uncompressedSize = readU32(content, pos + 24);
            int nameLen = readU16(content, pos + 28);
            int extraLen = readU16(content, pos + 30);
            int commentLen = readU16(content, pos + 32);
            if (compressedSize == 0xFFFFFFFFL || uncompressedSize == 0xFFFFFFFFL) {
                throw new IllegalArgumentException("上传文件解析失败：DOCX 不支持 ZIP64");
            }
            if (nameLen <= 0 || pos + 46 + nameLen + extraLen + commentLen > end) {
                throw new IllegalArgumentException("上传文件解析失败：DOCX 中央目录损坏");
            }
            if (uncompressedSize > MAX_DOCX_ENTRY_BYTES) {
                throw new IllegalArgumentException("上传文件解析失败：DOCX 条目解压大小超限");
            }
            totalUncompressed += uncompressedSize;
            if (totalUncompressed > MAX_DOCX_UNCOMPRESSED_BYTES) {
                throw new IllegalArgumentException("上传文件解析失败：DOCX 解压总大小超限");
            }
            String name = new String(content, pos + 46, nameLen, StandardCharsets.UTF_8);
            names.add(name);
            pos += 46 + nameLen + extraLen + commentLen;
        }
        return names;
    }

    private static int findEndOfCentralDirectory(byte[] content) {
        int minPos = Math.max(0, content.length - EOCD_MIN_LENGTH - MAX_ZIP_COMMENT);
        for (int i = content.length - EOCD_MIN_LENGTH; i >= minPos; i--) {
            if (readU32(content, i) == EOCD_SIGNATURE) {
                int commentLen = readU16(content, i + 20);
                if (i + EOCD_MIN_LENGTH + commentLen == content.length) {
                    return i;
                }
            }
        }
        return -1;
    }

    private static void validateText(byte[] content) {
        for (byte b : content) {
            if (b == 0) {
                throw new IllegalArgumentException("上传文件解析失败：文本文件包含非法二进制内容");
            }
        }
        String text = new String(content, StandardCharsets.UTF_8);
        int length = text.length();
        if (length == 0) {
            throw new IllegalArgumentException("上传文件解析失败：文件为空");
        }
        int abnormal = 0;
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            if (c == '\uFFFD') {
                abnormal++;
            } else if ((c < 0x20 && c != '\n' && c != '\r' && c != '\t' && c != '\f')
                    || c == 0x7F) {
                abnormal++;
            }
        }
        if ((double) abnormal / length > MAX_TEXT_ABNORMAL_RATIO) {
            throw new IllegalArgumentException("上传文件解析失败：文本文件包含异常控制字符");
        }
    }

    private static boolean startsWith(byte[] content, byte[] magic, int offset) {
        if (offset < 0 || offset + magic.length > content.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (content[offset + i] != magic[i]) {
                return false;
            }
        }
        return true;
    }

    private static int readU16(byte[] content, int offset) {
        return (content[offset] & 0xFF) | ((content[offset + 1] & 0xFF) << 8);
    }

    private static long readU32(byte[] content, int offset) {
        return (content[offset] & 0xFFL)
                | ((content[offset + 1] & 0xFFL) << 8)
                | ((content[offset + 2] & 0xFFL) << 16)
                | ((content[offset + 3] & 0xFFL) << 24);
    }

    private static byte[] readLimited(InputStream in, long declaredSize, long maxBytes, String sizeError)
            throws IOException {
        if (in == null) {
            throw new IllegalArgumentException("上传文件解析失败：文件为空");
        }
        if (declaredSize > maxBytes) {
            throw new IllegalArgumentException(sizeError);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(
                declaredSize > 0 && declaredSize < 8192 ? (int) declaredSize : 8192);
        byte[] buffer = new byte[8192];
        long total = 0L;
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (n == 0) {
                continue;
            }
            total += n;
            if (total > maxBytes) {
                throw new IllegalArgumentException(sizeError);
            }
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }
}
