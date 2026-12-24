package com.ruoyi.knows.service;

import com.ruoyi.knows.domain.KnowsUserMemory;

import java.util.List;

/**
 * 用户长期记忆服务（分层记忆的长期层）
 *
 * 写入：复盘总结 / 简历分析技能标签 / 周报薄弱点 三处自动沉淀，按内容指纹去重；
 * 读取：会话创建时按 (用户, 职业) 取最近若干条，拼成 ≤500 字的 Prompt 段注入角色提示词。
 *
 * 为什么长期记忆有价值：短期记忆只覆盖"本次面试最近的几轮"（4000 字预算截断），
 * 跨会话的稳定短板（例如"每次 GC 类问题都答不深"）会被丢掉；长期层把它沉淀下来，
 * 让下一场面试自动带上历史短板 —— 这也是"分层记忆"与"多带几轮历史"的本质区别。
 *
 * @author ruoyi
 */
public interface IKnowsUserMemoryService {

    /** 记忆类型：薄弱点 */
    String TYPE_WEAK = "0";
    /** 记忆类型：技能（来自简历分析） */
    String TYPE_SKILL = "1";
    /** 记忆类型：偏好 */
    String TYPE_PREF = "2";

    /** 来源：复盘总结 */
    String SRC_REVIEW = "0";
    /** 来源：简历分析 */
    String SRC_RESUME = "1";
    /** 来源：周报 */
    String SRC_WEEKLY = "2";

    /**
     * 批量沉淀记忆（按 (user, career, type, contentHash) 去重，重复项静默跳过）
     *
     * @return 实际新增条数
     */
    int upsert(Long userId, Long careerId, String memoryType, String sourceType, String sourceId,
               List<String> contents);

    /**
     * 拼装注入 Prompt 的记忆段（≤500 字，独立预算不挤占历史对话预算）
     * 无记忆时返回空串；返回非空时会异步回写 hit_count / last_hit_at。
     *
     * @param careerId 当前面试职业（同时取"该职业"与"通用(NULL)"的记忆）
     */
    String buildMemorySnippet(Long userId, Long careerId);

    /** 本人记忆列表（站内展示用） */
    List<KnowsUserMemory> listMine(Long userId, int limit);
}
