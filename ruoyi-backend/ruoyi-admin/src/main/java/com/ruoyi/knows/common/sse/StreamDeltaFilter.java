package com.ruoyi.knows.common.sse;

import com.ruoyi.knows.utils.ScoreBlockParser;

/**
 * 流式正文过滤器：累计待发缓冲，分隔符前缀跨 chunk 保留，命中评分块后全部吞掉。
 * 所有 feed 输出与 finish 输出拼接后必须等于 {@link ScoreBlockParser#stripScoreBlock(String)}。
 */
public class StreamDeltaFilter {

    private static final String SEPARATOR = ScoreBlockParser.SEPARATOR;

    private final StringBuilder pending = new StringBuilder();
    private boolean filtered;

    /**
     * 喂入一个上游 chunk，返回当前可安全下发的正文增量（可能为空串）。
     */
    public String feed(String chunk) {
        if (chunk == null || chunk.isEmpty() || filtered) {
            return "";
        }
        pending.append(chunk);
        int sepIdx = pending.indexOf(SEPARATOR);
        if (sepIdx >= 0) {
            filtered = true;
            String out = pending.substring(0, sepIdx);
            pending.setLength(0);
            return out;
        }
        int safeEnd = safeEmitLength();
        if (safeEnd <= 0) {
            return "";
        }
        String out = pending.substring(0, safeEnd);
        pending.delete(0, safeEnd);
        return out;
    }

    /**
     * 流结束冲刷尾部残留；已命中评分块则不再输出任何字符。
     */
    public String finish() {
        if (filtered) {
            pending.setLength(0);
            return "";
        }
        if (pending.length() == 0) {
            return "";
        }
        String out = pending.toString();
        pending.setLength(0);
        return out;
    }

    /** 返回可安全发出的结束下标（不含）：末尾最长匹配分隔符前缀的片段保留等待下一 chunk */
    private int safeEmitLength() {
        int bufLen = pending.length();
        int maxKeep = Math.min(bufLen, SEPARATOR.length() - 1);
        for (int keep = maxKeep; keep >= 1; keep--) {
            String tail = pending.substring(bufLen - keep);
            if (SEPARATOR.startsWith(tail)) {
                return bufLen - keep;
            }
        }
        return bufLen;
    }
}
