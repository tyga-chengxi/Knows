package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * M2 AI 模型版本化价格规则实体（knows_ai_price_rule）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_ai_price_rule")
public class KnowsAiPriceRule extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long ruleId;

    private String provider;
    private String model;
    private String priceVersion;
    /** 每百万输入 Token 单价（micros，1 元 = 1,000,000） */
    private Long inputMicrosPerMillion;
    /** 每百万输出 Token 单价（micros，1 元 = 1,000,000） */
    private Long outputMicrosPerMillion;
    private String currency;
    /** 0启用 1停用 */
    private String status;
}
