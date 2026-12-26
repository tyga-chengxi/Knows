package com.ruoyi.knows.ai.gateway;

import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;

/**
 * M2 Token 估算器（纯静态，L1 零库可测）。
 *
 * <p>仅在流式供应商未返回实报 usage 时回落估算并标注 {@code estimated=true}；
 * 中日韩字符按 ~1.5 字/token（权重 0.7）、ASCII 字符按 ~4 字/token（权重 0.25）估算。</p>
 */
public final class TokenEstimator {

    private TokenEstimator() {
    }

    public static int estimateText(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        double units = 0d;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isCjk(c)) {
                units += 0.7d;
            } else if (c <= 0x7F) {
                units += 0.25d;
            } else {
                units += 0.5d;
            }
        }
        return Math.max(1, (int) Math.ceil(units));
    }

    public static int estimatePrompt(Prompt prompt) {
        if (prompt == null || prompt.getInstructions() == null) {
            return 0;
        }
        int sum = 0;
        for (Message msg : prompt.getInstructions()) {
            if (msg != null && msg.getText() != null) {
                sum += estimateText(msg.getText()) + 4;
            }
        }
        return sum;
    }

    public static int estimateTexts(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return 0;
        }
        int sum = 0;
        for (String t : texts) {
            sum += estimateText(t);
        }
        return sum;
    }

    private static boolean isCjk(char c) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(c);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
                || block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS;
    }
}
