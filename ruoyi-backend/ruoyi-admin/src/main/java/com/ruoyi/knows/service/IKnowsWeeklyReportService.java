package com.ruoyi.knows.service;

import com.ruoyi.knows.domain.KnowsWeeklyReport;

import java.util.List;

/**
 * 周报复盘服务
 *
 * 链路：唯一键 (user_id, week_key) 抢占 → 汇总本周面试与投递数据 → LLM 生成复盘报告
 *      → 薄弱点沉淀为长期记忆 → 邮件推送（+ 站内可查）→ 回写生成/邮件双状态。
 *
 * 幂等：一周只生成一次（唯一键作抢占点）；失败可手动重生成（重生成走独立的发信日志键，不会被去重挡掉）。
 * 无数据不打扰：本周既无面试又无投递 → 标记「无数据跳过」，不发空邮件。
 *
 * @author ruoyi
 */
public interface IKnowsWeeklyReportService {

    /** 生成状态：生成中 */
    String ST_RUNNING = "0";
    /** 生成状态：已生成 */
    String ST_DONE = "1";
    /** 生成状态：失败 */
    String ST_FAILED = "2";
    /** 生成状态：无数据跳过 */
    String ST_NO_DATA = "3";

    /** 邮件状态：未发送 */
    String EMAIL_NONE = "0";
    /** 邮件状态：已发送 */
    String EMAIL_SENT = "1";
    /** 邮件状态：发送失败 */
    String EMAIL_FAILED = "2";
    /** 邮件状态：通道未配置 */
    String EMAIL_NO_CONFIG = "3";

    /** 定时任务入口：为所有开启周报的用户同步生成并发送本周周报，返回本轮实际生成条数 */
    int generateForAllEnabled();

    /** 定时任务入口（任务化）：为所有开启周报的用户提交周报生成任务，返回本轮提交任务数 */
    int enqueueForAllEnabled();

    /** 任务处理器入口：为指定用户生成指定 ISO 周（如 2026-W38）的周报；返回是否实际生成 */
    boolean generateForUser(Long userId, String weekKey);

    /** 手动重新生成（本人，覆盖本周报告并重新发信），返回周报ID */
    Long regenerate(Long reportId);

    /** 本人周报列表 */
    List<KnowsWeeklyReport> listMine(Long userId, int limit);

    /** 本人周报详情 */
    KnowsWeeklyReport getMine(Long userId, Long reportId);
}
