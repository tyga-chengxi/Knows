package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 职业类型表 knows_career
 *
 * @author 太馨元
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_career")
public class KnowsCareer extends KnowsBaseEntity {

    /** 职业ID */
    @TableId(type = IdType.AUTO)
    private Long careerId;

    /** 职业名称 */
    private String careerName;

    /** 职业描述/面试方向 */
    private String description;

    /** 归属类型（P公共字典 U个人自建） */
    private String ownerType;

    /** 归属用户ID（公共填0） */
    private Long ownerUserId;

    /** 显示排序 */
    private Integer sortOrder;

    /** 状态（0正常 1停用） */
    private String status;
}
