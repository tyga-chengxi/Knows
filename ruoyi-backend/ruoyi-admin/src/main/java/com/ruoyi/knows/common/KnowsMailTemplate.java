package com.ruoyi.knows.common;

import java.util.List;

/**
 * 邮件正文模板（内联样式 HTML，邮件客户端要求样式内联，故不用模板引擎也不用外链 CSS）
 *
 * 参照 soul_chat 验证码邮件的 table + inline style 写法：外层容器固定，内容分区拼装。
 * Markdown → HTML 只做最小子集（标题/列表/加粗/段落），不做完整解析 —— 周报正文由模型生成的
 * Markdown 结构固定（## 分段 + 有序列表），最小子集足够且没有引入解析器的必要。
 *
 * @author ruoyi
 */
public final class KnowsMailTemplate {

    private static final String BRAND = "Knows 秋招AI面试助手";

    private KnowsMailTemplate() {
    }

    /** 投递提醒的条目（由调用方组装好展示文案，模板只负责排版） */
    public record ReminderItem(String company, String position, String statusLabel, String appliedDate,
                              String idleText, String nextAction, String nextDate, boolean overdue) {
    }

    /** 外层容器：统一页头页脚与卡片样式 */
    public static String wrap(String title, String bodyHtml) {
        return "<div style=\"margin:0;padding:0;background-color:#f4f6f9;"
                + "font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,'Helvetica Neue',Arial,sans-serif;\">"
                + "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" "
                + "style=\"background-color:#f4f6f9;padding:32px 16px;\"><tr><td align=\"center\">"
                + "<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" "
                + "style=\"max-width:640px;width:100%;background:#ffffff;border-radius:14px;"
                + "box-shadow:0 4px 20px rgba(0,0,0,0.05);overflow:hidden;\">"
                // 页头
                + "<tr><td style=\"padding:22px 28px;border-bottom:1px solid #f0f1f5;\">"
                + "<span style=\"font-size:15px;font-weight:700;color:#165dff;\">" + escape(BRAND) + "</span>"
                + "<span style=\"font-size:13px;color:#86909c;margin-left:10px;\">" + escape(title) + "</span>"
                + "</td></tr>"
                // 主体
                + "<tr><td style=\"padding:24px 28px;font-size:14px;line-height:1.75;color:#1d2129;\">"
                + bodyHtml
                + "</td></tr>"
                // 页脚
                + "<tr><td style=\"padding:16px 28px;border-top:1px solid #f0f1f5;"
                + "font-size:11px;color:#c9cdd4;line-height:1.6;\">"
                + "本邮件由 Knows 自动发送。可在「个人中心 → 消息通知」一键关闭提醒，关闭后不再发送。"
                + "</td></tr>"
                + "</table></td></tr></table></div>";
    }

    /** 投递跟进提醒正文（一条一封汇总，而非一单一封） */
    public static String reminderBody(String greeting, List<ReminderItem> items, String footerTip) {
        StringBuilder sb = new StringBuilder();
        sb.append("<p style=\"margin:0 0 14px;\">").append(escape(greeting)).append("</p>");
        sb.append("<p style=\"margin:0 0 14px;color:#4e5969;\">以下投递需要你关注：</p>");

        for (ReminderItem item : items) {
            String border = item.overdue() ? "#ff7d00" : "#165dff";
            sb.append("<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" width=\"100%\" "
                    + "style=\"margin:0 0 10px;border:1px solid #f0f1f5;border-left:3px solid ").append(border)
                    .append(";border-radius:8px;background:#fafbfc;\"><tr><td style=\"padding:12px 14px;\">");

            sb.append("<div style=\"font-size:15px;font-weight:600;color:#1d2129;\">")
                    .append(escape(item.company()))
                    .append(item.position() == null || item.position().isBlank() ? "" : " · " + escape(item.position()))
                    .append("</div>");

            sb.append("<div style=\"margin-top:6px;font-size:13px;color:#4e5969;\">")
                    .append("当前进度：<b>").append(escape(item.statusLabel())).append("</b>");
            if (notBlank(item.appliedDate())) {
                sb.append("　投递于 ").append(escape(item.appliedDate()));
            }
            if (notBlank(item.idleText())) {
                sb.append("　").append(escape(item.idleText()));
            }
            sb.append("</div>");

            if (notBlank(item.nextAction()) || notBlank(item.nextDate())) {
                sb.append("<div style=\"margin-top:4px;font-size:13px;color:#4e5969;\">下一步：")
                        .append(escape(notBlank(item.nextAction()) ? item.nextAction() : "—"));
                if (notBlank(item.nextDate())) {
                    sb.append("　跟进日期：").append(escape(item.nextDate()))
                            .append(item.overdue() ? "（<span style=\"color:#ff7d00;\">已逾期</span>）" : "");
                }
                sb.append("</div>");
            }
            sb.append("</td></tr></table>");
        }

        if (notBlank(footerTip)) {
            sb.append("<p style=\"margin:14px 0 0;color:#86909c;font-size:12px;\">")
                    .append(escape(footerTip)).append("</p>");
        }
        return wrap("投递跟进提醒", sb.toString());
    }

    /** 周报正文：统计摘要 + Markdown 复盘报告（转最小 HTML） */
    public static String weeklyBody(String greeting, String rangeText, String statHtml, String reportMarkdown) {
        StringBuilder sb = new StringBuilder();
        sb.append("<p style=\"margin:0 0 6px;\">").append(escape(greeting)).append("</p>");
        if (notBlank(rangeText)) {
            sb.append("<p style=\"margin:0 0 16px;color:#86909c;font-size:12px;\">统计范围：")
                    .append(escape(rangeText)).append("</p>");
        }
        if (notBlank(statHtml)) {
            sb.append("<div style=\"padding:12px 14px;background:#f2f3f5;border-radius:8px;margin-bottom:16px;\">")
                    .append(statHtml).append("</div>");
        }
        sb.append("<div style=\"border-top:1px solid #f0f1f5;padding-top:14px;\">")
                .append(mdToSimpleHtml(reportMarkdown)).append("</div>");
        return wrap("本周学习复盘", sb.toString());
    }

    /**
     * Markdown → 最小 HTML 子集：## / ### 标题、- 与 1. 列表、**加粗**、空行分段
     * 先转义再套标签，避免模型输出里的尖括号被当作标签执行
     */
    public static String mdToSimpleHtml(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        boolean inList = false;
        for (String raw : markdown.split("\\R")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                if (inList) {
                    sb.append("</ul>");
                    inList = false;
                }
                continue;
            }
            if (line.startsWith("###")) {
                if (inList) { sb.append("</ul>"); inList = false; }
                sb.append("<h4 style=\"margin:14px 0 6px;font-size:14px;color:#1d2129;\">")
                        .append(inline(line.replaceAll("^#+\\s*", ""))).append("</h4>");
            } else if (line.startsWith("##")) {
                if (inList) { sb.append("</ul>"); inList = false; }
                sb.append("<h3 style=\"margin:16px 0 8px;font-size:15px;color:#165dff;\">")
                        .append(inline(line.replaceAll("^#+\\s*", ""))).append("</h3>");
            } else if (line.startsWith("#")) {
                if (inList) { sb.append("</ul>"); inList = false; }
                sb.append("<h3 style=\"margin:16px 0 8px;font-size:15px;color:#165dff;\">")
                        .append(inline(line.replaceAll("^#+\\s*", ""))).append("</h3>");
            } else if (line.matches("^[-*+]\\s+.*") || line.matches("^\\d+[.、)]\\s+.*")) {
                if (!inList) {
                    sb.append("<ul style=\"margin:6px 0 10px;padding-left:20px;\">");
                    inList = true;
                }
                String text = line.replaceAll("^([-*+]|\\d+[.、)])\\s*", "");
                sb.append("<li style=\"margin:4px 0;\">").append(inline(text)).append("</li>");
            } else {
                if (inList) { sb.append("</ul>"); inList = false; }
                sb.append("<p style=\"margin:8px 0;\">").append(inline(line)).append("</p>");
            }
        }
        if (inList) {
            sb.append("</ul>");
        }
        return sb.toString();
    }

    /** 行内标记：**加粗** → strong（内容已转义） */
    private static String inline(String text) {
        String escaped = escape(text);
        return escaped.replaceAll("\\*\\*(.+?)\\*\\*", "<strong>$1</strong>");
    }

    /** HTML 转义（模型产出与用户输入都可能含尖括号） */
    public static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
