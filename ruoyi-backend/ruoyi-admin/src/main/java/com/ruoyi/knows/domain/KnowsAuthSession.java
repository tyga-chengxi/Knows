package com.ruoyi.knows.domain;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.ruoyi.knows.common.KnowsBaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.util.Date;

/**
 * M3 服务端认证会话真源实体（对应 knows_auth_session）。
 *
 * <p>支持多端类型（web/admin/mini_program）、Refresh Token 轮换与重放全家族撤销、多设备列表与即时下线。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("knows_auth_session")
public class KnowsAuthSession extends KnowsBaseEntity {

    public static final String CLIENT_WEB = "web";
    public static final String CLIENT_ADMIN = "admin";
    public static final String CLIENT_MINI_PROGRAM = "mini_program";

    @TableId(type = IdType.INPUT)
    private String sessionId;

    /** 归属用户ID（sys_user.user_id） */
    private Long userId;

    /** 端类型：web / admin / mini_program */
    private String clientType;

    /** 设备标识 */
    private String deviceId;

    /** 刷新令牌家族ID（重放检测整族撤销） */
    private String refreshFamilyId;

    /** 当前有效 refresh token 的 SHA-256 哈希 */
    private String refreshHash;

    /** 上一轮已轮换 refresh token 哈希（用于重放检测） */
    private String prevRefreshHash;

    /** 签发时账号 token_version 快照 */
    private Integer tokenVersion;

    /** 签发时间 */
    private Date issuedAt;

    /** 滑动过期时间 */
    private Date expiresAt;

    /** 绝对过期上限时间 */
    private Date absoluteExpiresAt;

    /** 撤销时间（NULL 表示活跃） */
    private Date revokedAt;

    /** 撤销原因（logout/kick/revoke_all/replay/pwd_change） */
    private String revokeReason;

    /** 最近活跃时间 */
    private Date lastSeenAt;

    /** 客户端IP */
    private String ip;

    /** User-Agent 摘要 */
    private String ua;
}
