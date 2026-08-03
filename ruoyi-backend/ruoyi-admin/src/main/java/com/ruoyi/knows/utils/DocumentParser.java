package com.ruoyi.knows.utils;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.web.multipart.MultipartFile;


import java.nio.charset.StandardCharsets;

/**
 * @描述: 文本解析
 * @作者: 太馨元
 * @创建时间: 2026/7/30 16:22
 */
public class DocumentParser {

    /** 允许的文件后缀 */
    public static final String[] ALLOWED_EXTENSIONS = {"txt", "md", "pdf"};

    /** 单文件大小上限 10MB */
    public static final long MAX_FILE_SIZE = 10 * 1024 * 1024L;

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
            default -> throw new IllegalArgumentException("不支持的文件格式: " + ext + "，仅支持 txt/md/pdf");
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

    /** 解析 .pdf 占位（需要引入 PDFBox 依赖） */
    private static String parsePdf(MultipartFile file) throws Exception {
            try(var document= Loader.loadPDF(file.getBytes());
             var writer=new java.io.StringWriter()){

                var stripper=new PDFTextStripper();
                stripper.setSortByPosition(true);
                stripper.writeText(document,writer);
                return writer.toString().trim();
            }

    }

    private static String getExtension(String fileName) {
        if (fileName == null || !fileName.contains(".")) {
            throw new IllegalArgumentException("文件名缺少后缀");
        }
        return fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase();
    }
}