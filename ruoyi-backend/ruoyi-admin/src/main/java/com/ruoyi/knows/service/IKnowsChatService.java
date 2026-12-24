package com.ruoyi.knows.service;

import com.ruoyi.knows.domain.KnowsChatRecord;

import java.util.List;

public interface IKnowsChatService {

    /** 预算式历史切片：messages=时间升序的整轮记录；actualMaxRound=DB 真实最大轮号（未截断，供下一轮自增） */
    record PromptHistory(List<KnowsChatRecord> messages, int actualMaxRound) {
    }

    /** 查询会话历史（按时间升序全量，含闲聊；供前端回显与轮次统计） */
    List<KnowsChatRecord> getHistory(String sessionId);

    /**
     * 复盘用历史（按时间升序全量，**剔除闲聊**）
     * 闲聊与面试无关，纳入复盘只会稀释薄弱点判定的信号，故单独提供入口。
     */
    List<KnowsChatRecord> getReviewHistory(String sessionId);

    /**
     * 预算式最近历史：单次倒序查询最近若干轮，自最新轮向旧按字符预算截取「完整轮」。
     * 至少保留最新 1 轮；最新轮仅含 u（AI 中断）也整轮保留，不丢弃。
     *
     * @param sessionId   会话ID
     * @param budgetChars 历史文本字符预算（累计超预算即停止纳入更旧轮）
     * @param maxRounds   参与截取的最大轮数上限（安全帽，防极端长会话扫描全表）
     */
    PromptHistory getPromptHistory(String sessionId, int budgetChars, int maxRounds);

    /** 插入聊天记录，返回主键 recordId（供 done 事件回传） */
    Long insertRecord(KnowsChatRecord record);

    /** 清空上下文（all全清 / recent保近N轮） */
    void clearContext(String sessionId, String mode, Integer keepRounds);
}
