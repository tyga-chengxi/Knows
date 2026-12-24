package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 面试官表 knows_interviewer
 *
 * @author 太馨元
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_interviewer")
public class KnowsInterviewer extends KnowsBaseEntity {

    /** 面试官ID */
    @TableId(type = IdType.AUTO)
    private Long interviewerId;

    /** 所属职业ID */
    private Long careerId;

    /** 面试官名称 */
    private String interviewerName;

    /** 人设叠加段（选填：身份/语气/追问习惯） */
    private String personality;

    /** 归属类型（P公共面试官 U个人面试官） */
    private String ownerType;

    /** 归属用户ID（公共填0） */
    private Long ownerUserId;

    /** 压力追问开关（0关 1开） */
    private String pressureMode;

    /** 追问频次 1~3 */
    private Integer followupFrequency;

    /** 显示排序 */
    private Integer sortOrder;

    /** 状态（0正常 1停用） */
    private String status;
}
