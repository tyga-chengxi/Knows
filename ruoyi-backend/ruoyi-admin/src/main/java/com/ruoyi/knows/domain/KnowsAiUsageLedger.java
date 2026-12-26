package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * M2 AI 调用计量与成本台账实体（追加型审计表，无 del_flag）。
 */
@Data
@TableName("knows_ai_usage_ledger")
public class KnowsAiUsageLedger implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long ledgerId;

    private Long turnId;
    private Long taskId;
    private String sessionId;
    private Long userId;
    private String capability;
    private String provider;
    private String model;
    private Integer attemptNo;
    private Integer promptTokens;
    private Integer completionTokens;
    private Integer totalTokens;
    /** 0实报 1估算 */
    private Integer estimated;
    /** 本次成本（micros整数，1元=1000000） */
    private Long costMicros;
    private String priceVersion;
    private Integer latencyMs;
    private Integer ttftMs;
    /** SUCCEEDED / FAILED / CANCELLED / DEGRADED */
    private String status;
    private String errorCode;
    private String traceId;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createdAt;
}
