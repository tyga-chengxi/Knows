package com.ruoyi.knows.domain;

/**
 * 意图路由结果
 *
 * @param intent    意图标签（取值见 {@link com.ruoyi.knows.common.KnowsIntent}）
 * @param source    判定来源：rule=规则命中 / length=长度放电 / llm=模型分类 / fallback=回落默认
 * @param latencyMs 分类耗时（毫秒）；规则命中与长度放电为 0（未调用模型）
 *
 * @author ruoyi
 */
public record IntentResult(String intent, String source, long latencyMs) {
}
