package com.ruoyi.knows.service;

import com.ruoyi.knows.domain.KnowsRagEvalReport;
import com.ruoyi.knows.domain.vo.RagEvalResultVo;

import java.util.List;

/**
 * RAG 检索评测服务
 *
 * 定位：把「检索改得好不好」变成可复现的数字，而不是凭感觉。
 * 只做检索、不做生成 —— 因此零 LLM 生成成本，一次全量评测是秒级。
 *
 * 对照实验：candidateLimit ≤ 0 复现「改造前的不限窗口」行为，配合 useRerank 开关，
 * 可在同一份代码、同一份数据上跑出基线/中间态/改造后三组指标。
 *
 * @author ruoyi
 */
public interface RagEvalService {

    /**
     * 运行全量评测
     *
     * @param topN          评测取前 N 条（默认 3）
     * @param candidateLimit 候选窗口；null=用配置默认值；≤0=不限窗口（基线对照）
     * @param useRerank     是否启用重排
     * @param saveReport    是否落库报表
     */
    RagEvalResultVo run(int topN, Integer candidateLimit, boolean useRerank, boolean saveReport);

    /** 最近 N 次评测报表（按运行时间倒序） */
    List<KnowsRagEvalReport> recentReports(int limit);
}
