package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.io.Serializable;
import java.util.Date;

/**
 * M1 任务尝试审计实体（knows_task_attempt，每次领取租约记录一行）。
 *
 * <p>该表无 del_flag 列，故不继承 KnowsBaseEntity，仅保留审计字段。</p>
 */
@Data
@TableName("knows_task_attempt")
public class KnowsTaskAttempt implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long attemptId;

    /** 任务ID */
    private Long taskId;

    /** 尝试序号（从 1 开始，同一任务唯一） */
    private Integer attemptNo;

    /** 执行 worker 标识 */
    private String workerId;

    /** 状态：RUNNING/SUCCEEDED/FAILED */
    private String status;

    /** 开始时间 */
    private Date startedAt;

    /** 结束时间 */
    private Date finishedAt;

    /** 失败错误摘要 */
    private String errorMsg;

    /** 追踪号 */
    private String traceId;

    @TableField(fill = FieldFill.INSERT)
    private String createBy;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @TableField(fill = FieldFill.INSERT)
    private Date createTime;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updateBy;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Date updateTime;

    private String remark;
}
