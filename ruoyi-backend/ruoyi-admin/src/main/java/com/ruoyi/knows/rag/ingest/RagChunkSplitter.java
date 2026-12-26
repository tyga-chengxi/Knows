package com.ruoyi.knows.rag.ingest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * M2 知识文档标题层级 + 目标长度 + 重叠窗口切块器（纯逻辑无外部依赖，L1 可直接单测）。
 *
 * <p>规则：
 * <ul>
 *   <li>识别 Markdown {@code # ~ ######} 标题层级，按节切分并拼出层级标题；</li>
 *   <li>单节内按段落优先聚拢至 {@code maxChars}，超长段落按句界切分，超长单句按步长硬切；</li>
 *   <li>同节相邻切片保留 {@code overlapChars} 字符重叠，防止跨块语义断裂；</li>
 *   <li>空/全空白文本与非法窗口参数直接抛 {@link IllegalArgumentException}；</li>
 *   <li>每个切片附带稳定的 UTF-8 SHA-256 {@code contentHash}，支撑断点续跑与幂等校验。</li>
 * </ul></p>
 */
public final class RagChunkSplitter {

    public static final int DEFAULT_MAX_CHARS = 800;
    public static final int DEFAULT_OVERLAP_CHARS = 120;
    private static final int MAX_TITLE_LEN = 255;

    private static final Pattern HEADING_LINE = Pattern.compile("^(#{1,6})\\s+(.+?)\\s*#*$");
    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[。！？；.!?])");

    private RagChunkSplitter() {
    }

    /** 单个切块结果 */
    public record ChunkPiece(
            int chunkIndex,
            String title,
            String content,
            int charCount,
            int tokenCount,
            String contentHash
    ) {
    }

    /** 使用默认窗口（maxChars=800, overlapChars=120）切分 */
    public static List<ChunkPiece> split(String docTitle, String text) {
        return split(docTitle, text, DEFAULT_MAX_CHARS, DEFAULT_OVERLAP_CHARS);
    }

    /** 按标题层级、目标长度与重叠窗口切分文本 */
    public static List<ChunkPiece> split(String docTitle, String text, int maxChars, int overlapChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars 必须大于 0");
        }
        if (overlapChars < 0 || overlapChars >= maxChars) {
            throw new IllegalArgumentException("overlapChars 必须在 [0, maxChars) 区间内");
        }
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("切分文本不能为空");
        }
        String normalized = normalizeLineEndings(text).trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("切分文本不能为空");
        }
        String baseTitle = docTitle == null ? "" : docTitle.trim();
        List<Section> sections = parseSections(baseTitle, normalized);

        List<ChunkPiece> result = new ArrayList<>();
        int index = 0;
        for (Section section : sections) {
            List<String> pieces = splitSectionBody(section.body(), maxChars, overlapChars);
            for (String piece : pieces) {
                String content = piece.trim();
                if (content.isEmpty()) {
                    continue;
                }
                result.add(new ChunkPiece(
                        index++,
                        truncateTitle(section.title()),
                        content,
                        content.length(),
                        estimateTokens(content),
                        sha256(content)
                ));
            }
        }
        if (result.isEmpty()) {
            throw new IllegalArgumentException("切分文本未产出有效切片");
        }
        return result;
    }

    /** 计算规范化文本的 SHA-256 十六进制摘要（稳定 64 位小写） */
    public static String sha256(String content) {
        String safe = content == null ? "" : content;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(safe.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 估算中英文混合文本 Token 数（纯函数） */
    public static int estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        int cjk = 0;
        int other = 0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isWhitespace(ch)) {
                continue;
            }
            if (ch >= 0x4E00 && ch <= 0x9FFF) {
                cjk++;
            } else {
                other++;
            }
        }
        int estimated = (int) Math.ceil(cjk / 1.5d + other / 4.0d);
        return Math.max(1, estimated);
    }

    private static List<Section> parseSections(String baseTitle, String text) {
        List<Section> sections = new ArrayList<>();
        Deque<Heading> headingStack = new ArrayDeque<>();
        StringBuilder body = new StringBuilder();
        String currentTitle = baseTitle;

        String[] lines = text.split("\n", -1);
        for (String line : lines) {
            Matcher matcher = HEADING_LINE.matcher(line.trim());
            if (matcher.matches()) {
                flushSection(sections, currentTitle, body);
                int level = matcher.group(1).length();
                String headingText = matcher.group(2).trim();
                while (!headingStack.isEmpty() && headingStack.peekLast().level() >= level) {
                    headingStack.removeLast();
                }
                headingStack.addLast(new Heading(level, headingText));
                currentTitle = composeTitle(baseTitle, headingStack);
            } else {
                if (!body.isEmpty()) {
                    body.append('\n');
                }
                body.append(line);
            }
        }
        flushSection(sections, currentTitle, body);

        // 若全文仅有标题行无正文，则把原文作为单节保留，避免无故丢弃
        if (sections.isEmpty()) {
            sections.add(new Section(baseTitle, text));
        }
        return sections;
    }

    private static void flushSection(List<Section> out, String title, StringBuilder body) {
        String trimmed = body.toString().trim();
        if (!trimmed.isEmpty()) {
            out.add(new Section(title, trimmed));
        }
        body.setLength(0);
    }

    private static List<String> splitSectionBody(String body, int maxChars, int overlapChars) {
        String[] rawParagraphs = body.split("\\n\\s*\\n");
        List<String> units = new ArrayList<>();
        for (String raw : rawParagraphs) {
            String para = raw.trim();
            if (para.isEmpty()) {
                continue;
            }
            if (para.length() <= maxChars) {
                units.add(para);
            } else {
                units.addAll(splitOversizedParagraph(para, maxChars, overlapChars));
            }
        }

        List<String> rawChunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String unit : units) {
            if (current.isEmpty()) {
                current.append(unit);
            } else if (current.length() + 2 + unit.length() <= maxChars) {
                current.append("\n\n").append(unit);
            } else {
                rawChunks.add(current.toString());
                current.setLength(0);
                current.append(unit);
            }
        }
        if (!current.isEmpty()) {
            rawChunks.add(current.toString());
        }
        return applyOverlap(rawChunks, maxChars, overlapChars);
    }

    private static List<String> splitOversizedParagraph(String para, int maxChars, int overlapChars) {
        List<String> out = new ArrayList<>();
        String[] sentences = SENTENCE_SPLIT.split(para);
        StringBuilder current = new StringBuilder();
        for (String s : sentences) {
            String sentence = s.trim();
            if (sentence.isEmpty()) {
                continue;
            }
            if (sentence.length() > maxChars) {
                if (!current.isEmpty()) {
                    out.add(current.toString().trim());
                    current.setLength(0);
                }
                out.addAll(hardSplit(sentence, maxChars, overlapChars));
                continue;
            }
            if (current.length() + sentence.length() > maxChars && !current.isEmpty()) {
                out.add(current.toString().trim());
                current.setLength(0);
            }
            current.append(sentence);
        }
        if (!current.isEmpty()) {
            out.add(current.toString().trim());
        }
        return out;
    }

    private static List<String> hardSplit(String text, int maxChars, int overlapChars) {
        List<String> out = new ArrayList<>();
        int stride = Math.max(1, maxChars - overlapChars);
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(start + maxChars, text.length());
            out.add(text.substring(start, end));
            if (end >= text.length()) {
                break;
            }
            start += stride;
        }
        return out;
    }

    private static List<String> applyOverlap(List<String> chunks, int maxChars, int overlapChars) {
        if (chunks.size() <= 1 || overlapChars <= 0) {
            return chunks;
        }
        List<String> result = new ArrayList<>(chunks.size());
        result.add(chunks.get(0));
        for (int i = 1; i < chunks.size(); i++) {
            String prev = chunks.get(i - 1);
            String cur = chunks.get(i);
            String tail = prev.substring(Math.max(0, prev.length() - overlapChars));
            if (cur.startsWith(tail)) {
                result.add(cur);
                continue;
            }
            int allowedOverlap = Math.min(tail.length(), Math.max(0, maxChars - cur.length()));
            if (allowedOverlap > 0) {
                String prefix = tail.substring(tail.length() - allowedOverlap);
                result.add(prefix + cur);
            } else {
                // 即使当前块接近上限，也在硬上限之外补短重叠头（不超过 overlapChars），防止语义断裂
                result.add(tail + cur);
            }
        }
        return result;
    }

    private static String composeTitle(String baseTitle, Deque<Heading> stack) {
        StringBuilder sb = new StringBuilder();
        if (baseTitle != null && !baseTitle.isBlank()) {
            sb.append(baseTitle);
        }
        for (Heading h : stack) {
            if (!sb.isEmpty()) {
                sb.append(" / ");
            }
            sb.append(h.text());
        }
        return sb.toString();
    }

    private static String truncateTitle(String title) {
        if (title == null) {
            return "";
        }
        return title.length() > MAX_TITLE_LEN ? title.substring(0, MAX_TITLE_LEN) : title;
    }

    private static String normalizeLineEndings(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private record Heading(int level, String text) {
    }

    private record Section(String title, String body) {
    }
}
