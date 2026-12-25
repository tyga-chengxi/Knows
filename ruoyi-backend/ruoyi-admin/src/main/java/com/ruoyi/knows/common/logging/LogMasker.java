package com.ruoyi.knows.common.logging;

import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志脱敏工具：对自由文本里的邮箱、手机号、身份证号、密钥/令牌、口令字段做掩码。
 * 幂等、空值安全；既供 logback MaskingConverter 全局兜底，也供业务日志显式脱敏复用。
 */
public final class LogMasker {

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern ID_CARD = Pattern.compile("(?<![0-9A-Za-z])\\d{17}[0-9Xx](?![0-9A-Za-z])");
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(1[3-9]\\d)\\d{4}(\\d{4})(?!\\d)");
    private static final Pattern SK_KEY = Pattern.compile("\\bsk-[A-Za-z0-9_-]{8,}");
    private static final Pattern BEARER = Pattern.compile("(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]{8,}");
    private static final Pattern AUTH_HEADER = Pattern.compile(
            "(?i)(authorization[\"']?\\s*[:=]\\s*[\"']?)(?:Bearer\\s+)?[^\\s\"'&,;}\\]]+");
    private static final Pattern SECRET_KV = Pattern.compile(
            "(?i)((?:api[_-]?key|access[_-]?key|secret[_-]?key|secret|password|passwd|token)"
                    + "[\"']?\\s*[=:]\\s*[\"']?)([^\\s\"'&,;}\\]]+)");

    private LogMasker() {
    }

    /** 对整段日志文本做脱敏；null/空串原样返回 */
    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = replace(EMAIL, text, m -> maskEmailPart(m.group()));
        out = replace(ID_CARD, out, m -> m.group().substring(0, 3) + "***********" + m.group().substring(14));
        out = replace(PHONE, out, m -> m.group(1) + "****" + m.group(2));
        out = replace(SK_KEY, out, m -> "sk-***");
        out = replace(BEARER, out, m -> m.group(1) + "***");
        out = replace(AUTH_HEADER, out, m -> m.group(1) + "***");
        out = replace(SECRET_KV, out, m -> m.group(1) + "***");
        return out;
    }

    /** 邮箱掩码：保留首字符与域名，如 zhangsan@example.com → z***@example.com */
    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return email;
        }
        return maskEmailPart(email.trim());
    }

    private static String maskEmailPart(String email) {
        int at = email.indexOf('@');
        if (at <= 0 || at == email.length() - 1) {
            return email;
        }
        return email.charAt(0) + "***" + email.substring(at);
    }

    private static String replace(Pattern pattern, String input, Function<Matcher, String> replacer) {
        Matcher matcher = pattern.matcher(input);
        StringBuilder out = new StringBuilder(input.length());
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacer.apply(matcher)));
        }
        matcher.appendTail(out);
        return out.toString();
    }
}
