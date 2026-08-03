package com.ruoyi.knows.utils;
/**
 * @描述: 知识文档分片
 * @作者: 太馨元
 * @创建时间: 2026/7/30 16:18
 */
import java.util.ArrayList;
import java.util.List;

/**
 * 文本分片工具
 * 段落优先 → 句子二次切分 → 硬切兜底
 * 相邻 chunk 保留重叠字符，防止上下文断裂
 */
public class TextChunker {

    /** 单 chunk 最大字符数（约 512 token） */
    private static final int MAX_CHUNK_SIZE = 1500;

    /** 相邻 chunk 重叠字符数 */
    private static final int OVERLAP_SIZE = 20;

    /**
     * 将文本分片
     */
    public static List<String> chunk(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }

        // ① 按段落切（连续换行）
        String[] paragraphs = text.split("\\n\\s*\\n");
        List<String> chunks = new ArrayList<>();

        for (String para : paragraphs) {
            para = para.trim();
            if (para.isEmpty()) continue;

            if (para.length() <= MAX_CHUNK_SIZE) {
                chunks.add(para);
            } else {
                // ② 超长段落按句子切
                chunks.addAll(chunkBySentence(para));
            }
        }

        // ③ 追加重叠字符
        return applyOverlap(chunks);
    }

    /**
     * 按句子分割符二次切分
     */
    private static List<String> chunkBySentence(String text) {
        List<String> result = new ArrayList<>();
        String[] sentences = text.split("(?<=[。！？；])");
        StringBuilder current = new StringBuilder();

        for (String sentence : sentences) {
            if (sentence.isBlank()) continue;
            if (current.length() + sentence.length() > MAX_CHUNK_SIZE) {
                if (!current.isEmpty()) {
                    result.add(current.toString().trim());
                    current = new StringBuilder();
                }
                // ③ 单句超长则硬切
                if (sentence.length() > MAX_CHUNK_SIZE) {
                    result.addAll(forceChunk(sentence));
                } else {
                    current.append(sentence);
                }
            } else {
                current.append(sentence);
            }
        }
        if (!current.isEmpty()) {
            result.add(current.toString().trim());
        }
        return result;
    }

    /**
     * 硬切（按最大长度截断）
     */
    private static List<String> forceChunk(String text) {
        List<String> result = new ArrayList<>();
        for (int i = 0; i < text.length(); i += MAX_CHUNK_SIZE) {
            int end = Math.min(i + MAX_CHUNK_SIZE, text.length());
            result.add(text.substring(i, end));
        }
        return result;
    }

    /**
     * 相邻 chunk 追加重叠
     */
    private static List<String> applyOverlap(List<String> chunks) {
        if (chunks.size() <= 1) return chunks;

        List<String> result = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            String current = chunks.get(i);
            if (i > 0) {
                String prev = chunks.get(i - 1);
                String overlap = prev.substring(Math.max(0, prev.length() - OVERLAP_SIZE));
                current = overlap + current;
            }
            result.add(current);
        }
        return result;
    }
}