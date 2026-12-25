package com.ruoyi.knows.service;

import com.ruoyi.knows.common.QuotaReservation;
import com.ruoyi.knows.common.sse.SseStreamHandle;

import java.util.Map;

public interface AiService {

    /** 流式生成AI回复，SSE事件：intent / delta / ping / done / error */
    void chatStream(String sessionId, String userContent, SseStreamHandle handle, QuotaReservation reservation);

    /**
     * 面试复盘总结（方案A：每场面试仅一次，非流式同步调用）
     * 不依赖安全上下文（不调 SecurityUtils），线程/后台可安全调用；
     * 返回 {evaluation: 综合评价(200字内薄弱点总结), scoreTotal: 总体评分(1~10一位小数, 可能为null)}；
     * 无聊天记录或AI输出为空时返回 null。
     */
    Map<String, Object> summarizeSession(String sessionId);

    /**
     * 简历智能分析（非流式同步调用，耗时较长，调用方须在异步线程执行）
     * 不依赖安全上下文（不调 SecurityUtils），线程/后台可安全调用；
     * 返回 {report: Markdown体检报告正文, score: 综合评分1~10一位小数(可能null),
     *       skillTags: 英文逗号分隔技能标签(可能null), tokenUsage: 消耗token(可能null)}；
     * 简历文本为空或 AI 输出为空时返回 null。
     *
     * @param rawText          简历解析全文
     * @param targetCareerName 目标岗位方向名称（可空）
     * @param targetJd         目标岗位JD原文（可空，用于匹配度判断）
     */
    Map<String, Object> analyzeResume(String rawText, String targetCareerName, String targetJd);

    /**
     * 周报复盘（非流式同步调用，耗时较长，调用方须在异步线程/定时任务中执行）
     * 不依赖安全上下文（不调 SecurityUtils）；
     * 返回 {report: Markdown 复盘报告, weakPoints: 薄弱知识点列表(List&lt;String&gt;),
     *       tokenUsage: 消耗token(可能null)}；输入为空或 AI 输出为空时返回 null。
     *
     * @param statsText 本周统计摘要（面试场次/评分/投递进展等，由调用方汇总成紧凑文本）
     * @param userName  称呼（可空）
     */
    Map<String, Object> weeklyReview(String statsText, String userName);
}
