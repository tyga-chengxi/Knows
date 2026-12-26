package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Date;

/**
 * M1 幂等任务实体（knows_task，任务状态真源）。
 *
 * <p>由队列内部按 task_id 操作，不经过业务归属过滤；幂等键 uk_task_key 唯一。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_task")
public class KnowsTask extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long taskId;

    /** 幂等业务键（唯一） */
    private String taskKey;

    /** 任务类型（RESUME_ANALYSIS / WEEKLY_REPORT） */
    private String taskType;

    /** Redis Stream 键（stream:task:resume / stream:task:weekly） */
    private String streamKey;

    /** 业务类型 */
    private String bizType;

    /** 业务ID */
    private String bizId;

    /** 归属用户ID（可空） */
    private Long userId;

    /** 任务载荷 JSON（仅 ID 与业务键，禁止正文/密钥） */
    private String payload;

    /** 追踪号 */
    private String traceId;

    /** 状态：QUEUED/RUNNING/RETRY_WAIT/SUCCEEDED/FAILED/CANCELLED */
    private String status;

    /** 已尝试次数 */
    private Integer attemptCount;

    /** 最大尝试次数 */
    private Integer maxAttempts;

    /** 下次可见时间（延迟重试） */
    private Date nextVisibleAt;

    /** 租约持有者（worker） */
    private String leaseOwner;

    /** 租约过期时间 */
    private Date leaseExpiresAt;

    /** 最近错误摘要 */
    private String lastError;

    /** 进入 DLQ 时间 */
    private Date dlqAt;
}
