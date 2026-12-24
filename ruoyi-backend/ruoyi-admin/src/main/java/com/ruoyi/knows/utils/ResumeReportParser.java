package com.ruoyi.knows.utils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 简历体检报告解析工具
 *
 * AI 输出为固定分段的 Markdown 报告，其中「技能标签」段与末尾「评分：x.x/10」行属于结构化元信息：
 * 单独入库（skill_tags / score 列）并从报告正文中剥离，避免前端重复展示。
 *
 * 输出格式（约定）：
 *   ## 综合评价
 *   ...
 *   ## 技能标签
 *   Java, Spring Boot, MySQL
 *   评分：7.5/10
 *
 * 解析容错：任一项解析失败返回 null/原文本，不抛异常、不阻塞报告入库（报告原文始终保留）。
 *
 * @author Knows
 */
public class ResumeReportParser {

    /** 技能标签段标题关键字 */
    private static final Pattern TAG_HEADING = Pattern.compile("^#{0,6}\\s*\\**\\s*技能标签\\s*\\**\\s*[:：]?\\s*$");

    /** 任意 Markdown 标题行（用于判断技能标签段结束） */
    private static final Pattern ANY_HEADING = Pattern.compile("^#{1,6}\\s+\\S.*$");

    /** 评分行：形如「评分：x.x/10」，命中取一位小数 */
    private static final Pattern SCORE_PATTERN = Pattern.compile("评分\\s*[：:]\\s*(\\d+(?:\\.\\d+)?)\\s*/\\s*10");

    /** 技能标签段内需要剔掉的前缀（列表符号、序号） */
    private static final Pattern TAG_PREFIX = Pattern.compile("^\\s*(?:[-*+•]|\\d+[.、)])\\s*");

    /** 技能标签入库上限（knows_resume_analysis.skill_tags varchar(500)） */
    private static final int TAGS_MAX_LEN = 500;

    /** 单个技能标签最大长度（超长视为误抓正文） */
    private static final int TAG_MAX_ITEM_LEN = 30;

    private ResumeReportParser() {
    }

    /**
     * 解析综合评分：命中返回保留1位小数（限 1~10），未命中返回 null
     */
    public static BigDecimal parseScore(String full) {
        if (full == null || full.isEmpty()) {
            return null;
        }
        Matcher m = SCORE_PATTERN.matcher(full);
        if (!m.find()) {
            return null;
        }
        BigDecimal score = new BigDecimal(m.group(1)).setScale(1, RoundingMode.HALF_UP);
        if (score.compareTo(BigDecimal.ONE) < 0 || score.compareTo(BigDecimal.TEN) > 0) {
            return null;
        }
        return score;
    }

    /**
     * 解析技能标签：命中返回英文逗号分隔的标签串，未命中返回 null
     * 归一化：中文逗号/分号/顿号统一为英文逗号，去重、去空、限制单个长度与总长度
     */
    public static String parseSkillTags(String full) {
        List<String> sectionLines = extractTagSectionLines(full);
        if (sectionLines.isEmpty()) {
            return null;
        }
        LinkedHashSet<String> tags = new LinkedHashSet<>();
        for (String line : sectionLines) {
            String cleaned = TAG_PREFIX.matcher(line).replaceFirst("");
            for (String token : cleaned.split("[,，;；、|]")) {
                String tag = token.replace("*", "").trim();
                if (tag.isEmpty() || tag.length() > TAG_MAX_ITEM_LEN) {
                    continue;
                }
                tags.add(tag);
            }
        }
        if (tags.isEmpty()) {
            return null;
        }
        String joined = String.join(",", tags);
        return joined.length() > TAGS_MAX_LEN ? joined.substring(0, TAGS_MAX_LEN) : joined;
    }

    /**
     * 剥离元信息块：去掉「技能标签」整段与末尾评分行，返回纯报告正文；
     * 无法定位时原样返回（宁可多展示，不丢内容）
     */
    public static String stripMetaBlock(String full) {
        if (full == null || full.isEmpty()) {
            return full;
        }
        List<String> lines = splitLines(full);
        StringBuilder sb = new StringBuilder();
        boolean inTagSection = false;
        for (String line : lines) {
            if (TAG_HEADING.matcher(line).matches()) {
                inTagSection = true;
                continue;
            }
            if (inTagSection) {
                // 技能标签段遇到下一个标题即结束
                if (ANY_HEADING.matcher(line).matches()) {
                    inTagSection = false;
                    sb.append(line).append('\n');
                }
                continue;
            }
            if (SCORE_PATTERN.matcher(line).find()) {
                continue;
            }
            sb.append(line).append('\n');
        }
        // 折叠多余空行（3 个以上连续换行压成 2 个）
        return sb.toString().replaceAll("\\n{3,}", "\n\n").trim();
    }

    /**
     * 提取指定标题段落的正文（不含标题行），到下一个标题或文本结束为止；未找到返回 null
     * 标题匹配忽略 Markdown 井号数量与加粗符号
     */
    public static String extractSection(String report, String headingKeyword) {
        if (report == null || report.isEmpty() || headingKeyword == null || headingKeyword.isEmpty()) {
            return null;
        }
        List<String> lines = splitLines(report);
        StringBuilder sb = new StringBuilder();
        boolean inSection = false;
        for (String line : lines) {
            if (!inSection) {
                // 标题行内含关键字即视为该段起点（如 "## 综合评价" / "**综合评价：**"）
                if (ANY_HEADING.matcher(line).matches() && line.contains(headingKeyword)) {
                    inSection = true;
                }
                continue;
            }
            if (ANY_HEADING.matcher(line).matches() || SCORE_PATTERN.matcher(line).find()) {
                break;
            }
            sb.append(line).append('\n');
        }
        String section = sb.toString().trim();
        return section.isEmpty() ? null : section;
    }

    /** 提取「技能标签」段的原始行（不含标题行）；未找到返回空列表 */
    private static List<String> extractTagSectionLines(String full) {
        if (full == null || full.isEmpty()) {
            return List.of();
        }
        List<String> lines = splitLines(full);
        List<String> section = new ArrayList<>();
        boolean inSection = false;
        for (String line : lines) {
            if (!inSection) {
                if (TAG_HEADING.matcher(line).matches()) {
                    inSection = true;
                }
                continue;
            }
            if (ANY_HEADING.matcher(line).matches() || SCORE_PATTERN.matcher(line).find()) {
                break;
            }
            if (!line.isBlank()) {
                section.add(line);
            }
        }
        return section;
    }

    private static List<String> splitLines(String text) {
        return Arrays.asList(text.split("\\R"));
    }
}
