package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Date;

/**
 * 用户长期记忆（分层记忆的「长期层」）
 *
 * 短期记忆 = knows_chat_record + token 预算截断；长期记忆 = 本表。
 * 三个写入来源：复盘总结(0) / 简历分析技能标签(1) / 周报薄弱点(2)。
 * 唯一键 (user_id, career_id, memory_type, content_hash) 保证同一要点不重复沉淀。
 *
 * @author ruoyi
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_user_memory")
public class KnowsUserMemory extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long memoryId;

    private Long userId;

    /** 职业方向ID（NULL=通用记忆） */
    private Long careerId;

    /** 记忆类型（0薄弱点 1技能 2偏好） */
    private String memoryType;

    /** 记忆内容（一条一个要点） */
    private String content;

    /** 内容指纹（md5，去重用） */
    private String contentHash;

    /** 来源（0复盘总结 1简历分析 2周报） */
    private String sourceType;

    /** 来源业务ID（sessionId / analysisId / reportId） */
    private String sourceId;

    /** 被注入 Prompt 次数 */
    private Integer hitCount;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date lastHitAt;

    /** 状态（0正常 1停用） */
    private String status;
}
