package com.ruoyi.knows.utils;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L1 零库单测：AudioValidator（16k 单声道 16bit PCM WAV 头校验、5MB 与 60s 上限）
 */
class AudioValidatorTest {

    /** 构造标准 44 字节 WAV 文件头 */
    private static byte[] buildWavHeader(
            String riffMagic,
            String waveMagic,
            int audioFormat,
            int channels,
            int sampleRate,
            int bitsPerSample,
            String dataMagic,
            int dataBytes
    ) {
        ByteBuffer buf = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        buf.put(riffMagic.getBytes(StandardCharsets.US_ASCII)); // 0..3
        buf.putInt(36 + dataBytes);                             // 4..7
        buf.put(waveMagic.getBytes(StandardCharsets.US_ASCII)); // 8..11
        buf.put("fmt ".getBytes(StandardCharsets.US_ASCII));    // 12..15
        buf.putInt(16);                                         // 16..19
        buf.putShort((short) audioFormat);                      // 20..21
        buf.putShort((short) channels);                         // 22..23
        buf.putInt(sampleRate);                                 // 24..27
        buf.putInt(sampleRate * channels * (bitsPerSample / 8));// 28..31 byteRate
        buf.putShort((short) (channels * (bitsPerSample / 8))); // 32..33 blockAlign
        buf.putShort((short) bitsPerSample);                    // 34..35
        buf.put(dataMagic.getBytes(StandardCharsets.US_ASCII)); // 36..39
        buf.putInt(dataBytes);                                  // 40..43
        return buf.array();
    }

    @Test
    void valid16kMono16bitPcmWavWithin60sPasses() throws IOException {
        int sixtySecondsBytes = 60 * 16000 * 2;
        byte[] header = buildWavHeader("RIFF", "WAVE", 1, 1, 16000, 16, "data", sixtySecondsBytes);

        AudioValidator.ValidationResult result = AudioValidator.validate(44L + sixtySecondsBytes, new ByteArrayInputStream(header));
        assertThat(result.isValid).isTrue();
        assertThat(result.errorMsg).isNull();
    }

    @Test
    void rejectsOversizedFileOver5MB() throws IOException {
        byte[] header = buildWavHeader("RIFF", "WAVE", 1, 1, 16000, 16, "data", 32000);
        long over5Mb = 5L * 1024 * 1024 + 1;

        AudioValidator.ValidationResult result = AudioValidator.validate(over5Mb, new ByteArrayInputStream(header));
        assertThat(result.isValid).isFalse();
        assertThat(result.errorMsg).contains("5MB");
    }

    @Test
    void rejectsTruncatedHeaderAndInvalidMagic() throws IOException {
        AudioValidator.ValidationResult truncated = AudioValidator.validate(20, new ByteArrayInputStream(new byte[20]));
        assertThat(truncated.isValid).isFalse();

        byte[] badMagic = buildWavHeader("OggS", "WAVE", 1, 1, 16000, 16, "data", 32000);
        AudioValidator.ValidationResult badMagicResult = AudioValidator.validate(44 + 32000, new ByteArrayInputStream(badMagic));
        assertThat(badMagicResult.isValid).isFalse();
    }

    @Test
    void rejectsInvalidAudioFormatChannelsSampleRateOrBitDepth() throws IOException {
        byte[] stereo = buildWavHeader("RIFF", "WAVE", 1, 2, 16000, 16, "data", 32000);
        assertThat(AudioValidator.validate(32044, new ByteArrayInputStream(stereo)).isValid).isFalse();

        byte[] rate44k = buildWavHeader("RIFF", "WAVE", 1, 1, 44100, 16, "data", 32000);
        assertThat(AudioValidator.validate(32044, new ByteArrayInputStream(rate44k)).isValid).isFalse();

        byte[] bits8 = buildWavHeader("RIFF", "WAVE", 1, 1, 16000, 8, "data", 32000);
        assertThat(AudioValidator.validate(32044, new ByteArrayInputStream(bits8)).isValid).isFalse();

        byte[] nonPcm = buildWavHeader("RIFF", "WAVE", 3, 1, 16000, 16, "data", 32000);
        assertThat(AudioValidator.validate(32044, new ByteArrayInputStream(nonPcm)).isValid).isFalse();
    }

    @Test
    void rejectsMissingDataChunkAndDurationOver60Seconds() throws IOException {
        byte[] missingData = buildWavHeader("RIFF", "WAVE", 1, 1, 16000, 16, "LIST", 32000);
        assertThat(AudioValidator.validate(32044, new ByteArrayInputStream(missingData)).isValid).isFalse();

        int sixtyOneSecondsBytes = 61 * 16000 * 2;
        byte[] over60s = buildWavHeader("RIFF", "WAVE", 1, 1, 16000, 16, "data", sixtyOneSecondsBytes);
        AudioValidator.ValidationResult result = AudioValidator.validate(44L + sixtyOneSecondsBytes, new ByteArrayInputStream(over60s));
        assertThat(result.isValid).isFalse();
        assertThat(result.errorMsg).contains("60秒");
    }
}
