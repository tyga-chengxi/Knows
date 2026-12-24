package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * API调用配额表 knows_api_quota
 * 角色维度限流：配额绑定系统角色（sys_role），不支持用户单独额度。
 *
 * @author ruoyi
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_api_quota")
public class KnowsApiQuota extends KnowsBaseEntity {

    /** 配额ID */
    @TableId(type = IdType.AUTO)
    private Long quotaId;

    /** 系统角色ID（sys_role） */
    private Long roleId;

    /** API类型（0=ASR语音 1=AI大模型） */
    private String apiType;

    /** 每日上限（0=不限，管理员豁免） */
    private Integer dailyLimit;

    /** 每月上限（0=不限） */
    private Integer monthlyLimit;
}
