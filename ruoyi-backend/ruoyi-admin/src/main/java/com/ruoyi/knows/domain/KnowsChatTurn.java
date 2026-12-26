package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.util.Date;

/**
 * M2 AI 对话回合实体（knows_chat_turn，回合状态与幂等真源）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_chat_turn")
public class KnowsChatTurn extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long turnId;

    private String sessionId;
    private Long userId;
    private String idempotencyKey;
    /** 仅 QUEUED/RUNNING 存 sessionId，终态置 NULL，依赖唯一索引防同会话并发 */
    private String activeSessionLock;
    private Long retryOfTurnId;
    private Integer roundNum;
    private String userContent;
    private String intent;
    private String intentSource;
    private Integer intentMs;
    /** QUEUED / RUNNING / SUCCEEDED / FAILED / CANCELLED */
    private String status;
    /** 0否 1是 */
    private Integer cancelRequested;
    private Integer lastSeq;
    private String assistantContent;
    private Long recordId;
    private BigDecimal questionScore;
    private String suggestion;
    private String citationsJson;
    /** 0未结算 1已结算 */
    private Integer quotaSettled;
    private String errorCode;
    private String errorMsg;
    private String traceId;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date startedAt;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date finishedAt;
}
