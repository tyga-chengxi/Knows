package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 面试官角色配置表 knows_role
 *
 * @author ruoyi
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_role")
public class KnowsRole extends KnowsBaseEntity {

    /** 面试官角色ID */
    @TableId(type = IdType.AUTO)
    private Long roleId;

    /** 角色名称 */
    private String roleName;

    /** AI人设System Prompt */
    private String systemPrompt;

    /** 面试难度 1~5 */
    private Integer difficultyLevel;

    /** 压力追问开关（0关 1开） */
    private String pressureMode;

    /** 追问频次 1~3 */
    private Integer followupFrequency;

    /** 显示排序 */
    private Integer sortOrder;

    /** 状态（0正常 1停用） */
    private String status;
}
