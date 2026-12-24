package com.ruoyi.knows.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.ruoyi.knows.domain.KnowsInterviewSession;
import com.ruoyi.knows.domain.vo.KnowsReviewVo;
import com.ruoyi.knows.domain.vo.KnowsSessionVo;

public interface IKnowsSessionService {

    /**
     * 创建会话（三步向导：职业 × 难度1~5 × 面试官；可选关联一份已完成分析的简历）
     * @param resumeId 关联简历ID（可空）；非空时校验归属并快照简历摘要供角色Prompt注入
     */
    KnowsInterviewSession createSession(Long careerId, Integer difficultyLevel, Long interviewerId, Long resumeId);

    /** 查询会话 */
    KnowsInterviewSession getSession(String sessionId);

    /** 结束会话（状态0→1；CAS 仅成功者触发异步复盘总结） */
    void endSession(String sessionId);

    /**
     * 结束会话（异步线程专用入口，不做归属校验、不触碰 SecurityUtils）
     * 场景：AI 对话链路在 aiSseExecutor 线程中识别到「结束面试」意图时直接结束会话；
     * 归属与进行中状态已由 Controller 在提交线程池前校验，故此处只做 CAS + 触发异步总结。
     *
     * @return true=本次调用完成了结束动作；false=已被并发请求/归档抢先结束
     */
    boolean endSessionBySystem(String sessionId);

    /** 重试异步总结（仅已结束/已归档且无评价的会话，归属校验通过后触发） */
    void retrySummary(String sessionId);

    /** 校验会话归属 + 状态=进行中 */
    KnowsInterviewSession validateActive(String sessionId);

    /** 校验会话归属（存在 + 属于当前用户，admin 放行），不校验状态；返回会话 */
    KnowsInterviewSession validateOwnership(String sessionId);

    /** 分页查询历史会话列表（受行级数据过滤，含面试官名） */
    IPage<KnowsSessionVo> pageSessions(int pageNum, int pageSize, String status);

    /** 复盘详情：会话信息 + 面试官名 + 全量打分问答 */
    KnowsReviewVo getReviewDetail(String sessionId);
}
