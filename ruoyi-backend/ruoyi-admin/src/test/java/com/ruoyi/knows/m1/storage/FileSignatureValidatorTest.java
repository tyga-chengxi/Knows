package com.ruoyi.knows.m1.storage;

import com.ruoyi.knows.storage.FileSignatureValidator;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L1 零库单测：FileSignatureValidator（PDF/DOCX/TXT/MD/WAV 魔数、ZIP 结构与防 zip bomb、大小上限）。
 */
class FileSignatureValidatorTest {

    @Test
    void pdfMagicPassesAndForgedOrTruncatedRejected() {
        byte[] validPdf = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n".getBytes(StandardCharsets.US_ASCII);
        assertThatCode(() -> FileSignatureValidator.validateResume(validPdf, "pdf")).doesNotThrowAnyException();
        assertThatCode(() -> FileSignatureValidator.validateKnowledge(validPdf, ".PDF")).doesNotThrowAnyException();

        byte[] forged = "MZ\u0090\u0000not a pdf".getBytes(StandardCharsets.ISO_8859_1);
        assertThatThrownBy(() -> FileSignatureValidator.validateResume(forged, "pdf"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PDF");

        byte[] truncated = "%PD".getBytes(StandardCharsets.US_ASCII);
        assertThatThrownBy(() -> FileSignatureValidator.validateResume(truncated, "pdf"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PDF");
    }

    @Test
    void docxValidZipPassesAndMissingRequiredPartsRejected() throws IOException {
        byte[] validDocx = buildZip(
                new ZipPart("[Content_Types].xml", "<Types/>"),
                new ZipPart("word/document.xml", "<w:document/>")
        );
        assertThatCode(() -> FileSignatureValidator.validateResume(validDocx, "docx")).doesNotThrowAnyException();

        byte[] missingDoc = buildZip(new ZipPart("[Content_Types].xml", "<Types/>"));
        assertThatThrownBy(() -> FileSignatureValidator.validateResume(missingDoc, "docx"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DOCX");

        byte[] missingContentTypes = buildZip(new ZipPart("word/document.xml", "<w:document/>"));
        assertThatThrownBy(() -> FileSignatureValidator.validateKnowledge(missingContentTypes, "docx"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DOCX");

        byte[] notZip = "plain text pretending to be docx".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> FileSignatureValidator.validateResume(notZip, "docx"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("DOCX");
    }

    @Test
    void docxRejectsTooManyEntriesAndZipBombDeclaredSize() throws IOException {
        ZipPart[] tooMany = new ZipPart[FileSignatureValidator.MAX_DOCX_ENTRIES + 1];
        tooMany[0] = new ZipPart("[Content_Types].xml", "<Types/>");
        tooMany[1] = new ZipPart("word/document.xml", "<w:document/>");
        for (int i = 2; i < tooMany.length; i++) {
            tooMany[i] = new ZipPart("word/part-" + i + ".xml", "x");
        }
        byte[] manyEntriesDocx = buildZip(tooMany);
        assertThatThrownBy(() -> FileSignatureValidator.validateResume(manyEntriesDocx, "docx"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("条目过多");

        byte[] zipBomb = buildZip(
                new ZipPart("[Content_Types].xml", "<Types/>"),
                new ZipPart("word/document.xml", "<w:document/>")
        );
        tamperFirstCentralDirUncompressedSize(zipBomb, FileSignatureValidator.MAX_DOCX_ENTRY_BYTES + 1);
        assertThatThrownBy(() -> FileSignatureValidator.validateResume(zipBomb, "docx"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("解压大小超限");
    }

    @Test
    void textAndMarkdownAllowUtf8AndRejectNulOrControlChars() {
        byte[] utf8 = "# 个人简历\n熟练掌握 Java 17、Spring Boot 3 与 MySQL。\n".getBytes(StandardCharsets.UTF_8);
        assertThatCode(() -> FileSignatureValidator.validateResume(utf8, "md")).doesNotThrowAnyException();
        assertThatCode(() -> FileSignatureValidator.validateKnowledge(utf8, "txt")).doesNotThrowAnyException();

        byte[] withNul = new byte[]{'h', 'e', 'l', 0x00, 'o'};
        assertThatThrownBy(() -> FileSignatureValidator.validateResume(withNul, "txt"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("二进制");

        byte[] ctrlHeavy = new byte[]{0x01, 0x02, 0x03, 'a', 'b', 'c', 0x04, 0x05};
        assertThatThrownBy(() -> FileSignatureValidator.validateKnowledge(ctrlHeavy, "md"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("控制字符");
    }

    @Test
    void rejectsUnsupportedExtensionEmptyAndOversizedStream() {
        assertThat(FileSignatureValidator.isSupportedDocumentExtension("pdf")).isTrue();
        assertThat(FileSignatureValidator.isSupportedDocumentExtension(".DOCX")).isTrue();
        assertThat(FileSignatureValidator.isSupportedDocumentExtension("exe")).isFalse();

        assertThatThrownBy(() -> FileSignatureValidator.validateResume("abc".getBytes(StandardCharsets.UTF_8), "exe"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("pdf/docx/txt/md");

        assertThatThrownBy(() -> FileSignatureValidator.validateResume(new byte[0], "txt"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("为空");

        long over10Mb = FileSignatureValidator.MAX_DOCUMENT_SIZE + 1;
        assertThatThrownBy(() -> FileSignatureValidator.validateResume(
                new ByteArrayInputStream(new byte[]{1, 2, 3}), over10Mb, "txt"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("10MB");
    }

    @Test
    void wavValidationDelegatesConsistentlyToAudioValidator() {
        byte[] validWav = buildPcmWav(16000, 1, 16, 3200);
        assertThatCode(() -> FileSignatureValidator.validateWav(validWav)).doesNotThrowAnyException();

        byte[] stereoWav = buildPcmWav(16000, 2, 16, 3200);
        assertThatThrownBy(() -> FileSignatureValidator.validateWav(stereoWav))
                .isInstanceOf(IllegalArgumentException.class);

        byte[] notWav = "not a wav audio payload".getBytes(StandardCharsets.US_ASCII);
        assertThatThrownBy(() -> FileSignatureValidator.validateWav(notWav))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> FileSignatureValidator.validateWav(
                new ByteArrayInputStream(validWav), FileSignatureValidator.MAX_AUDIO_SIZE + 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("5MB");
    }

    private static byte[] buildZip(ZipPart... parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (ZipPart part : parts) {
                zos.putNextEntry(new ZipEntry(part.name()));
                zos.write(part.body().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static void tamperFirstCentralDirUncompressedSize(byte[] zip, long declaredSize) {
        for (int i = 0; i <= zip.length - 46; i++) {
            if (zip[i] == 0x50 && zip[i + 1] == 0x4B && zip[i + 2] == 0x01 && zip[i + 3] == 0x02) {
                ByteBuffer.wrap(zip, i + 24, 4).order(ByteOrder.LITTLE_ENDIAN).putInt((int) declaredSize);
                return;
            }
        }
        throw new IllegalStateException("Central directory header not found");
    }

    private static byte[] buildPcmWav(int sampleRate, int channels, int bitsPerSample, int dataBytes) {
        ByteBuffer buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(36 + dataBytes);
        buf.put("WAVE".getBytes(StandardCharsets.US_ASCII));
        buf.put("fmt ".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(16);
        buf.putShort((short) 1);
        buf.putShort((short) channels);
        buf.putInt(sampleRate);
        buf.putInt(sampleRate * channels * (bitsPerSample / 8));
        buf.putShort((short) (channels * (bitsPerSample / 8)));
        buf.putShort((short) bitsPerSample);
        buf.put("data".getBytes(StandardCharsets.US_ASCII));
        buf.putInt(dataBytes);
        return buf.array();
    }

    private record ZipPart(String name, String body) {
    }
}
