package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Date;

/**
 * M1 任务 Outbox 实体（knows_task_outbox，与业务写入同事务）。
 *
 * <p>Outbox Relay 扫描 NEW 行并 XADD 到 Redis Streams，成功后标记 PUBLISHED。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_task_outbox")
public class KnowsTaskOutbox extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long outboxId;

    /** 任务ID */
    private Long taskId;

    /** 任务幂等键 */
    private String taskKey;

    /** 目标 Redis Stream 键 */
    private String streamKey;

    /** 事件类型：ENQUEUE / RETRY */
    private String eventType;

    /** 完整消息信封 JSON（taskId/taskKey/taskType/traceId/attemptNo） */
    private String payload;

    /** 状态：NEW / PUBLISHED / FAILED */
    private String status;

    /** Relay 投递重试次数 */
    private Integer retryCount;

    /** 下次可投递时间 */
    private Date availableAt;

    /** 投递成功时间 */
    private Date publishedAt;

    /** 最近投递错误 */
    private String lastError;
}
