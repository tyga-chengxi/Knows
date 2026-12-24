package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * @描述: 提示词模板
 * @作者: 太馨元
 * @创建时间: 2026/8/24 15:01
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_prompt_template")
public class KnowsPromptTemplate extends KnowsBaseEntity {

    /** 模板ID */
    @TableId(type = IdType.AUTO)
    private Long templateId;

    /** 关联职业ID */
    private Long careerId;

    /** 面试难度 1~5 */
    private Integer difficultyLevel;

    /** 该职业该难度完整系统提示词（支持内置变量） */
    private String systemPrompt;

    /** 状态（0正常 1停用） */
    private String status;


}