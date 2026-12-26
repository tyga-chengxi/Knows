package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Date;

/**
 * M3 手机号统一账号主表实体（对应 knows_account，与 sys_user.user_id 1:1 唯一关联）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_account")
public class KnowsAccount extends KnowsBaseEntity {

    @TableId(type = IdType.AUTO)
    private Long accountId;

    /** 关联 sys_user.user_id（1:1唯一） */
    private Long userId;

    /** 统一登录手机号（全站唯一） */
    private String phone;

    /** 手机号最近核验时间 */
    private Date phoneVerifiedAt;

    /** 全局令牌版本号（改密/封禁/全量撤销递增） */
    private Integer tokenVersion;

    /** 状态（0正常 1停用） */
    private String status;
}
