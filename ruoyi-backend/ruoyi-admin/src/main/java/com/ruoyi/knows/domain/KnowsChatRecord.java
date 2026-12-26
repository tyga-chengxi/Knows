package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

/**
 * @描述: 历史会话实体
 * @作者: 太馨元
 * @创建时间: 2026/8/3 10:14
 */
@Data
@TableName("knows_chat_record")
public class KnowsChatRecord {

    @TableId(type = IdType.AUTO)
    private Long recordId;

    /** 会话ID */
    private String sessionId;

    /** 发送方（u=用户 a=AI助手） */
    private String sender;

    /** 对话文本内容 */
    private String content;

    /** 内容类型（0文字 1ASR语音转写） */
    private String contentType;

    /** 关联知识库ID */
    private Long knowledgeRefId;

    /** 轮序号（一问一答同号） */
    private Integer roundNum;

    /** 本题评分（仅assistant侧） */
    private BigDecimal questionScore;

    /** 本题优化建议 */
    private String suggestion;

    /** 消耗token数 */
    private Integer tokenUsage;

    /** 意图标签（仅用户行；取值见 KnowsIntent，NULL=历史数据未分类） */
    private String intent;

    /** 意图判定耗时（毫秒；规则命中/长度放电为0，可据此统计模型分类占比） */
    private Integer intentMs;

    /** 检索耗时（毫秒；本次未检索时为NULL） */
    private Integer retrieveMs;

    /** 重排耗时（毫秒；未启用或降级跳过时为NULL） */
    private Integer rerankMs;

    /** 是否命中知识库（0未命中 1命中；NULL=本次未检索） */
    private Integer retrievalHit;

    /** M2 关联回合ID（可空，兼容旧路径） */
    private Long turnId;

    /** M2 RAG 命中引用 JSON（可空） */
    private String citationsJson;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createdAt;
}