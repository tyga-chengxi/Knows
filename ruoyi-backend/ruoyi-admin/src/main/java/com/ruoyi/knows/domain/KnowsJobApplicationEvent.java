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
 * 投递进度事件实体（状态时间线）
 * 创建记录写一条（fromStatus=null）；状态变更写一条；手动补记进度写一条（toStatus=null）
 *
 * @author ruoyi
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_job_application_event")
public class KnowsJobApplicationEvent extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long eventId;

    private Long applicationId;

    /** 归属用户ID（冗余，便于行级过滤） */
    private Long userId;

    /** 变更前状态（创建/备注类事件为null） */
    private String fromStatus;

    /** 变更后状态（备注类事件为null） */
    private String toStatus;

    @JsonFormat(pattern = "yyyy-MM-dd")
    private Date eventDate;

    /** 事件备注 */
    private String note;
}
