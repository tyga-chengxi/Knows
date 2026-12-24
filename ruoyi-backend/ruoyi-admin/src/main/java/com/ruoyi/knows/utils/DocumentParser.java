package com.ruoyi.knows.utils;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.web.multipart.MultipartFile;


import java.nio.charset.StandardCharsets;

/**
 * @描述: 文本解析
 * @作者: 太馨元
 * @创建时间: 2026/7/30 16:22
 */
public class DocumentParser {

    /** 允许的文件后缀（docx 为简历场景补充，知识库上传同时受益） */
    public static final String[] ALLOWED_EXTENSIONS = {"txt", "md", "pdf", "docx"};

    /** 单文件大小上限 10MB */
    public static final long MAX_FILE_SIZE = 10 * 1024 * 1024L;

    /** PDF 可抽取文本下限：低于此值视为扫描件/图片型 PDF（无法用于分析或检索） */
    private static final int PDF_MIN_TEXT_LENGTH = 30;

    /**
     * 校验文件并提取纯文本
     */
    public static String parse(MultipartFile file) throws Exception {
        // 校验大小
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("文件大小不能超过10MB");
        }

        String fileName = file.getOriginalFilename();
        String ext = getExtension(fileName);

        return switch (ext) {
            case "txt" -> parseTxt(file);
            case "md" -> parseMd(file);
            case "pdf" -> parsePdf(file);
            case "docx" -> parseDocx(file);
            default -> throw new IllegalArgumentException(
                    "不支持的文件格式: " + ext + "，仅支持 txt/md/pdf/docx（.doc 请另存为 .docx 后重试）");
        };
    }

    /** 解析 .txt */
    private static String parseTxt(MultipartFile file) throws Exception {
        return new String(file.getBytes(), StandardCharsets.UTF_8);
    }

    /** 解析 .md：去掉 Markdown 标记 */
    private static String parseMd(MultipartFile file) throws Exception {
        String content = new String(file.getBytes(), StandardCharsets.UTF_8);
        // 去掉 Markdown 语法标记
        return content
                .replaceAll("^#{1,6}\\s+", "")     // 标题标记
                .replaceAll("\\*\\*(.*?)\\*\\*", "$1")  // 粗体
                .replaceAll("\\*(.*?)\\*", "$1")         // 斜体
                .replaceAll("`{1,3}[^`]*`{1,3}", "")     // 行内代码/代码块
                .replaceAll("!\\[.*?\\]\\(.*?\\)", "")   // 图片
                .replaceAll("\\[.*?\\]\\(.*?\\)", "")    // 链接
                .replaceAll("^[\\s]*[-*+][\\s]", "")     // 无序列表
                .replaceAll("^[\\s]*\\d+\\.\\s", "")     // 有序列表
                .replaceAll("^\\|.*\\|$", "")            // 表格行
                .replaceAll("[-*_]{3,}", "")             // 分割线
                .replaceAll(">\\s?", "")                 // 引用
                .trim();
    }

    /** 解析 .pdf（PDFBox 抽文本；扫描件抽不出内容时直接报错，避免下游拿到空文本） */
    private static String parsePdf(MultipartFile file) throws Exception {
            try(var document= Loader.loadPDF(file.getBytes());
             var writer=new java.io.StringWriter()){

                var stripper=new PDFTextStripper();
                stripper.setSortByPosition(true);
                stripper.writeText(document,writer);
                String text = writer.toString().trim();
                if (text.length() < PDF_MIN_TEXT_LENGTH) {
                    throw new IllegalArgumentException(
                            "未能从该 PDF 中提取到文字（可能是扫描件/图片型 PDF），请上传可复制文字的 PDF 或 DOCX");
                }
                return text;
            }

    }

    /** 解析 .docx（POI 抽取，保留正文与表格的原始顺序） */
    private static String parseDocx(MultipartFile file) throws Exception {
        try (XWPFDocument document = new XWPFDocument(file.getInputStream());
             XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
            String text = extractor.getText();
            return text == null ? "" : text.trim();
        }
    }

    private static String getExtension(String fileName) {
        if (fileName == null || !fileName.contains(".")) {
            throw new IllegalArgumentException("文件名缺少后缀");
        }
        return fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase();
    }
}