package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.util.Date;

/**
 * 消息通知发送日志（提醒/周报共用）
 *
 * 三重职责：
 *   ① 发信占位防重：唯一键 (user_id, notify_type, biz_key)，先插入占位再发信，插入冲突即说明本轮已占用
 *   ② 站内可查：「我的周报 → 提醒记录」直接读本表
 *   ③ 失败重试计数：attempt 超上限不再重试
 *
 * 不继承 KnowsBaseEntity：追加型日志，无逻辑删除语义
 *
 * @author ruoyi
 */
@Data
@TableName("knows_notify_log")
public class KnowsNotifyLog {

    @TableId(type = IdType.AUTO)
    private Long logId;

    private Long userId;

    /** 通知类型（0投递跟进提醒 1周报） */
    private String notifyType;

    /** 业务键（提醒=yyyy-MM-dd；周报=yyyy-Www） */
    private String bizKey;

    /** 关联业务ID（周报=reportId） */
    private String bizId;

    private String title;

    /** 内容摘要（站内展示） */
    private String summary;

    /** 涉及条数（提醒=待跟进投递数） */
    private Integer targetCount;

    /** 状态（0占位中 1已发送 2发送失败 3通道未配置 4跳过无数据） */
    private String status;

    /** 尝试次数（含失败重试） */
    private Integer attempt;

    private String email;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date sentAt;

    private String errorMsg;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date createTime;

    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date updateTime;
}
