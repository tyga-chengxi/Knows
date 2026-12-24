package com.ruoyi.knows.common;

import java.util.Set;

/**
 * 面试对话意图标签（意图路由的取值集合，供路由层与数据层共用）
 *
 * 说明：之所以不把标签放在 IntentRouter 里，是因为查询层（getPromptHistory / 复盘总结）
 * 需要按「不入上下文的意图」做 SQL 过滤，放在 common 下可避免 service → agent 的反向依赖。
 *
 * @author ruoyi
 */
public final class KnowsIntent {

    private KnowsIntent() {
    }

    /** 正常作答（默认意图，也是所有异常情况下的兜底） */
    public static final String ANSWER = "ANSWER";
    /** 跳过本题 / 要求下一题 / 表示不会 */
    public static final String SKIP = "SKIP";
    /** 要求重新提问（没听清、题意不清） */
    public static final String REASK = "REASK";
    /** 请求提示或思路 */
    public static final String HINT = "HINT";
    /** 要求结束面试 */
    public static final String END = "END";
    /** 闲聊或与面试无关的内容 */
    public static final String CHITCHAT = "CHITCHAT";

    /** 全部合法标签（模型分类结果的白名单校验用） */
    public static final Set<String> ALL = Set.of(ANSWER, SKIP, REASK, HINT, END, CHITCHAT);

    /**
     * 不进入面试上下文的意图：
     * 闲聊既不参与对话历史拼装，也不参与复盘总结，避免污染评分与上下文预算。
     * （老数据 intent 为 NULL，SQL 过滤时按 is null 放行，向后兼容）
     */
    public static final Set<String> CONTEXT_EXCLUDED = Set.of(CHITCHAT);
}
