package com.ruoyi.knows.utils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.WeekFields;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 周报周标识与任务键规则（服务、任务入队与 Handler 共用同一口径）。
 *
 * <p>周标识采用 ISO 周（如 2026-W38，与 WeekFields.ISO 对齐，避免跨年周边界歧义）；
 * 任务键固定 {@code weekly-report:{weekKey}:{userId}}。</p>
 */
public final class WeeklyReportKeys {

    private static final WeekFields ISO = WeekFields.ISO;
    private static final Pattern WEEK_KEY_PATTERN = Pattern.compile("^(\\d{4})-W(\\d{2})$");

    private WeeklyReportKeys() {
    }

    /** ISO 周标识，如 2026-W38 */
    public static String weekKeyOf(LocalDate date) {
        if (date == null) {
            throw new IllegalArgumentException("日期不能为空");
        }
        return date.get(ISO.weekBasedYear()) + "-W"
                + String.format("%02d", date.get(ISO.weekOfWeekBasedYear()));
    }

    /** 由周标识反推该周周一（ISO 第 1 周为包含 1 月 4 日的那一周） */
    public static LocalDate weekStartOf(String weekKey) {
        LocalDate monday = parseWeekStart(weekKey);
        return monday;
    }

    /** 由周标识推算该周周日（周一 + 6 天） */
    public static LocalDate weekEndOf(String weekKey) {
        return parseWeekStart(weekKey).plusDays(6);
    }

    /** 周报任务幂等键：weekly-report:{weekKey}:{userId} */
    public static String reportTaskKey(String weekKey, Long userId) {
        if (weekKey == null || !WEEK_KEY_PATTERN.matcher(weekKey.trim()).matches()) {
            throw new IllegalArgumentException("周标识格式应为 yyyy-Www: " + weekKey);
        }
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("用户ID不能为空");
        }
        return "weekly-report:" + weekKey.trim() + ":" + userId;
    }

    private static LocalDate parseWeekStart(String weekKey) {
        if (weekKey == null) {
            throw new IllegalArgumentException("周标识不能为空");
        }
        String normalized = weekKey.trim();
        Matcher matcher = WEEK_KEY_PATTERN.matcher(normalized);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("周标识格式应为 yyyy-Www: " + weekKey);
        }
        int year = Integer.parseInt(matcher.group(1));
        int week = Integer.parseInt(matcher.group(2));
        LocalDate monday = LocalDate.of(year, 1, 4)
                .with(ISO.dayOfWeek(), DayOfWeek.MONDAY.getValue())
                .plusWeeks(week - 1L);
        if (!normalized.equals(weekKeyOf(monday))) {
            throw new IllegalArgumentException("周标识超出该年周数范围: " + weekKey);
        }
        return monday;
    }
}
