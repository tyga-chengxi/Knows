package com.ruoyi.knows.utils;

import java.io.IOException;
import java.io.InputStream;

/**
 * WAV 音频头校验工具（一句话ASR硬性约束）
 * 校验规则（架构定稿）：
 *   1. 魔数：偏移0=RIFF、偏移8=WAVE
 *   2. fmt 块：channels==1、sampleRate==16000、bitsPerSample==16
 *   3. 大小：file.size <= 5MB
 *   4. 时长：data 块字节数 / 16000 / 2 <= 60s（data 块缺失视为非法）
 *
 * 返回校验结论（isValid + errorMsg），供 Controller 组装 400 错误。
 *
 * @author ruoyi
 */
public class AudioValidator {

    /** 单声道 */
    private static final int EXPECT_CHANNELS = 1;
    /** 采样率 16k */
    private static final int EXPECT_SAMPLE_RATE = 16000;
    /** 位深 16bit */
    private static final int EXPECT_BITS = 16;
    /** 文件大小上限 5MB */
    private static final long MAX_FILE_SIZE = 5L * 1024 * 1024;
    /** 时长上限 60 秒（data 字节数 / 16000采样 / 2字节每采样） */
    private static final int MAX_SECONDS = 60;

    /** 校验结论 */
    public static class ValidationResult {
        public final boolean isValid;
        public final String errorMsg;

        public ValidationResult(boolean isValid, String errorMsg) {
            this.isValid = isValid;
            this.errorMsg = errorMsg;
        }

        public static ValidationResult ok() {
            return new ValidationResult(true, null);
        }

        public static ValidationResult fail(String msg) {
            return new ValidationResult(false, msg);
        }
    }

    private AudioValidator() {
    }

    /**
     * 校验 WAV 文件，返回结论。
     *
     * @param fileSize 文件字节数
     * @param in       文件输入流（仅读取头 44+ 字节）
     */
    public static ValidationResult validate(long fileSize, InputStream in) throws IOException {
        // 大小校验
        if (fileSize > MAX_FILE_SIZE) {
            return ValidationResult.fail("音频大小超过5MB");
        }
        // 读取固定头（44 字节标准 WAV 头 + data 块信息解析）
        byte[] header = new byte[44];
        int read = 0;
        while (read < 44) {
            int n = in.read(header, read, 44 - read);
            if (n < 0) {
                break;
            }
            read += n;
        }
        if (read < 44) {
            return ValidationResult.fail("音频格式不符：需16k单声道16bit WAV");
        }

        // 魔数校验：偏移0=RIFF、偏移8=WAVE
        if (!"RIFF".equals(new String(header, 0, 4, java.nio.charset.StandardCharsets.US_ASCII))
                || !"WAVE".equals(new String(header, 8, 4, java.nio.charset.StandardCharsets.US_ASCII))) {
            return ValidationResult.fail("音频格式不符：需16k单声道16bit WAV");
        }

        // fmt 块解析：audioFormat(偏移20)、channels(偏移22)、sampleRate(偏移24)、bitsPerSample(偏移34)
        int audioFormat = readLE16(header, 20);
        int channels = readLE16(header, 22);
        int sampleRate = readLE32(header, 24);
        int bitsPerSample = readLE16(header, 34);

        if (channels != EXPECT_CHANNELS) {
            return ValidationResult.fail("音频格式不符：需16k单声道16bit WAV");
        }
        if (sampleRate != EXPECT_SAMPLE_RATE) {
            return ValidationResult.fail("音频格式不符：需16k单声道16bit WAV");
        }
        if (bitsPerSample != EXPECT_BITS) {
            return ValidationResult.fail("音频格式不符：需16k单声道16bit WAV");
        }
        if (audioFormat != 1) { // 1=PCM 无压缩
            return ValidationResult.fail("音频格式不符：需16k单声道16bit WAV");
        }

        // data 块解析：偏移36=子块ID、偏移40=data 字节数
        if (!"data".equals(new String(header, 36, 4, java.nio.charset.StandardCharsets.US_ASCII))) {
            return ValidationResult.fail("音频格式不符：需16k单声道16bit WAV");
        }
        long dataBytes = readLE32(header, 40) & 0xFFFFFFFFL;

        // 时长校验：data 字节数 / 采样率 / 2字节每采样 <= 60s
        long seconds = dataBytes / EXPECT_SAMPLE_RATE / 2;
        if (seconds > MAX_SECONDS) {
            return ValidationResult.fail("音频时长超过60秒");
        }

        return ValidationResult.ok();
    }

    private static int readLE16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static int readLE32(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }
}
