package com.ruoyi.knows.utils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 评分块解析工具
 * 解析 AI 输出末尾的【评分与建议】块，用于入库评分与优化建议。
 * 分隔符及之后的内容不会展示给候选人，仅系统记录。
 *
 * 格式：
 *   【评分与建议】
 *   评分：7.5/10
 *   建议：你对候选人本题表现的优化建议
 *
 * @author Knows
 */
public class ScoreBlockParser {

    /** 分隔符常量（精确字符串，正文禁止出现） */
    public static final String SEPARATOR = "【评分与建议】";

    /** 评分正则：评分[：:]\s*(\d+(?:\.\d)?)/10 */
    private static final Pattern SCORE_PATTERN = Pattern.compile("评分[：:]\\s*(\\d+(?:\\.\\d)?)/10");

    /** 建议正则：建议[：:]\s*([^\n]+) */
    private static final Pattern SUGGESTION_PATTERN = Pattern.compile("建议[：:]\\s*([^\\n]+)");

    /** 建议入库最大长度 */
    private static final int SUGGESTION_MAX_LEN = 1000;

    private ScoreBlockParser() {
    }

    /**
     * 查找分隔符起始位置；找不到返回 -1
     */
    public static int findSeparator(String text) {
        if (text == null || text.isEmpty()) {
            return -1;
        }
        return text.indexOf(SEPARATOR);
    }

    /**
     * 解析评分：输入分隔符之后的评分块片段，命中返回四舍五入保留1位小数，未命中返回 null
     */
    public static BigDecimal parseScore(String scoreBlock) {
        if (scoreBlock == null || scoreBlock.isEmpty()) {
            return null;
        }
        Matcher m = SCORE_PATTERN.matcher(scoreBlock);
        if (!m.find()) {
            return null;
        }
        return new BigDecimal(m.group(1)).setScale(1, RoundingMode.HALF_UP);
    }

    /**
     * 解析建议：输入分隔符之后的评分块片段，命中返回 trim 后超1000截断的文本，未命中返回 null
     */
    public static String parseSuggestion(String scoreBlock) {
        if (scoreBlock == null || scoreBlock.isEmpty()) {
            return null;
        }
        Matcher m = SUGGESTION_PATTERN.matcher(scoreBlock);
        if (!m.find()) {
            return null;
        }
        String s = m.group(1).trim();
        return s.length() > SUGGESTION_MAX_LEN ? s.substring(0, SUGGESTION_MAX_LEN) : s;
    }

    /**
     * 去除评分块：返回分隔符之前的纯正文；无分隔符时原样返回
     */
    public static String stripScoreBlock(String fullAnswer) {
        if (fullAnswer == null || fullAnswer.isEmpty()) {
            return fullAnswer;
        }
        int idx = findSeparator(fullAnswer);
        if (idx < 0) {
            return fullAnswer;
        }
        return fullAnswer.substring(0, idx);
    }
}
