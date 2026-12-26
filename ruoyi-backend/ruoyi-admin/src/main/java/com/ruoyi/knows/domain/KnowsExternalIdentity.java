package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Date;

/**
 * M3 外部身份绑定表实体（对应 knows_external_identity，如微信小程序 openid/unionid）。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_external_identity")
public class KnowsExternalIdentity extends KnowsBaseEntity {

    public static final String PROVIDER_WECHAT_MP = "wechat_mp";

    @TableId(type = IdType.AUTO)
    private Long identityId;

    /** 归属用户ID（sys_user.user_id） */
    private Long userId;

    /** 外部身份提供方（如 wechat_mp） */
    private String provider;

    /** 应用ID（如小程序AppID） */
    private String appId;

    /** 外部主体唯一标识（如 openid） */
    private String subject;

    /** 微信开放平台 unionid（可空） */
    private String unionid;

    /** 绑定时间 */
    private Date boundAt;

    /** 解绑时间 */
    private Date unboundAt;

    /** 状态（0已绑定 1已解绑） */
    private String status;
}
