-- ============================================================
-- Knows M3 多端统一账号与服务端会话撤销增量脚本（待人工验证，不实际连库）
-- 决策依据：M3 执行计划（M3-D2A / M3-D4A）
-- 内容：
--   PART 1  新建 knows_account（手机号唯一账号主体，1:1 关联 sys_user.user_id）
--   PART 2  新建 knows_external_identity（微信小程序等外部身份唯一绑定表）
--   PART 3  新建 knows_auth_session（服务端会话真源，支持 refresh 轮换、重放检测、多设备下线与即时撤销）
--   PART 4  新建 knows_sms_code_log（短信验证码发送审计与限流留痕表）
--   PART 5  存量 sys_user 合法手机号幂等回填 knows_account
--   PART 6  执行后验证查询（只读）与注释态回滚说明
-- 前置依赖：已执行 knows_deploy_20260825.sql（sys_user 基础表已存在）
-- 幂等：建表 create table if not exists；存量回填 insert ignore，重复执行安全。
-- 行级过滤：均含 user_id 索引，由 KnowsAuthSessionService / KnowsAccountAuthService 强制按本人 user_id 过滤。
-- 日期：2026-12-26
-- ============================================================

SET NAMES utf8mb4;


-- ################ PART 1/6 手机号统一账号主表 knows_account（幂等） ################

create table if not exists knows_account (
    account_id bigint not null auto_increment comment '账号ID',
    user_id bigint not null comment '关联 sys_user.user_id（1:1唯一）',
    phone varchar(20) not null comment '统一登录手机号（全站唯一）',
    phone_verified_at datetime(3) default null comment '手机号最近核验时间',
    token_version int not null default 1 comment '全局令牌版本号（改密/封禁/全量撤销递增）',
    status char(1) not null default '0' comment '状态（0正常 1停用）',
    del_flag char(1) not null default '0' comment '删除标志（0存在 2删除）',
    create_by varchar(64) default '' comment '创建者',
    create_time datetime default current_timestamp comment '创建时间',
    update_by varchar(64) default '' comment '更新者',
    update_time datetime default current_timestamp on update current_timestamp comment '更新时间',
    remark varchar(500) default null comment '备注',
    primary key (account_id),
    unique key uk_knows_account_user (user_id),
    unique key uk_knows_account_phone (phone),
    key idx_knows_account_status (status, del_flag)
) engine=innodb default charset=utf8mb4 comment='Knows M3 手机号统一账号主表';


-- ################ PART 2/6 外部身份绑定表 knows_external_identity（幂等） ################

create table if not exists knows_external_identity (
    identity_id bigint not null auto_increment comment '外部身份记录ID',
    user_id bigint not null comment '归属用户ID（sys_user.user_id）',
    provider varchar(32) not null comment '外部身份提供方（如 wechat_mp）',
    app_id varchar(64) not null default '' comment '应用ID（如小程序AppID）',
    subject varchar(128) not null comment '外部主体唯一标识（如 openid）',
    unionid varchar(128) default null comment '微信开放平台 unionid（可空）',
    bound_at datetime(3) not null default current_timestamp(3) comment '绑定时间',
    unbound_at datetime(3) default null comment '解绑时间',
    status char(1) not null default '0' comment '状态（0已绑定 1已解绑）',
    del_flag char(1) not null default '0' comment '删除标志（0存在 2删除）',
    create_by varchar(64) default '' comment '创建者',
    create_time datetime default current_timestamp comment '创建时间',
    update_by varchar(64) default '' comment '更新者',
    update_time datetime default current_timestamp on update current_timestamp comment '更新时间',
    remark varchar(500) default null comment '备注',
    primary key (identity_id),
    unique key uk_ext_provider_subject (provider, app_id, subject),
    key idx_ext_user (user_id),
    key idx_ext_unionid (provider, unionid)
) engine=innodb default charset=utf8mb4 comment='Knows M3 外部身份绑定表（微信小程序等）';


-- ################ PART 3/6 服务端会话表 knows_auth_session（幂等） ################

create table if not exists knows_auth_session (
    session_id varchar(64) not null comment '服务端会话ID（UUID）',
    user_id bigint not null comment '归属用户ID（sys_user.user_id）',
    client_type varchar(16) not null comment '端类型：web / admin / mini_program',
    device_id varchar(128) not null default '' comment '设备标识',
    refresh_family_id varchar(64) not null comment '刷新令牌家族ID（重放检测整族撤销）',
    refresh_hash char(64) not null comment '当前有效 refresh token 的 SHA-256 哈希',
    prev_refresh_hash char(64) default null comment '上一轮已轮换 refresh token 哈希（重放检测）',
    token_version int not null default 1 comment '签发时账号 token_version 快照',
    issued_at datetime(3) not null default current_timestamp(3) comment '签发时间',
    expires_at datetime(3) not null comment '滑动过期时间',
    absolute_expires_at datetime(3) not null comment '绝对过期上限时间',
    revoked_at datetime(3) default null comment '撤销时间（NULL 表示活跃）',
    revoke_reason varchar(64) default null comment '撤销原因（logout/kick/revoke_all/replay/pwd_change）',
    last_seen_at datetime(3) not null default current_timestamp(3) comment '最近活跃时间',
    ip varchar(64) default '' comment '客户端IP',
    ua varchar(255) default '' comment 'User-Agent 摘要',
    del_flag char(1) not null default '0' comment '删除标志（0存在 2删除）',
    create_by varchar(64) default '' comment '创建者',
    create_time datetime default current_timestamp comment '创建时间',
    update_by varchar(64) default '' comment '更新者',
    update_time datetime default current_timestamp on update current_timestamp comment '更新时间',
    primary key (session_id),
    key idx_session_user_active (user_id, revoked_at, expires_at),
    key idx_session_family (refresh_family_id),
    key idx_session_refresh (refresh_hash)
) engine=innodb default charset=utf8mb4 comment='Knows M3 服务端认证会话与轮换表';


-- ################ PART 4/6 短信验证码发送审计表 knows_sms_code_log（幂等） ################

create table if not exists knows_sms_code_log (
    log_id bigint not null auto_increment comment '记录ID',
    phone varchar(20) not null comment '目标手机号（脱敏/规范号码）',
    scene varchar(32) not null comment '场景：login / bind / rebind',
    client_ip varchar(64) default '' comment '请求来源IP',
    provider varchar(32) not null default 'stub' comment '发送通道（stub/aliyun）',
    send_status varchar(16) not null default 'SENT' comment 'SENT / RATE_LIMITED / FAILED',
    error_msg varchar(255) default '' comment '失败原因',
    created_at datetime(3) not null default current_timestamp(3) comment '发送时间',
    primary key (log_id),
    key idx_sms_phone_time (phone, created_at),
    key idx_sms_ip_time (client_ip, created_at)
) engine=innodb default charset=utf8mb4 comment='Knows M3 短信验证码发送审计表';


-- ################ PART 5/6 存量用户手机号幂等回填（幂等） ################

insert ignore into knows_account (user_id, phone, phone_verified_at, token_version, status, create_by, remark)
select u.user_id, trim(u.phonenumber), now(3), 1, '0', 'migration_m3', 'backfill from sys_user'
from sys_user u
where u.del_flag = '0'
  and u.phonenumber is not null
  and trim(u.phonenumber) <> ''
  and length(trim(u.phonenumber)) >= 7;


-- ################ PART 6/6 执行后只读验证查询（待人工验证） ################
-- SELECT table_name FROM information_schema.tables
--  WHERE table_schema = DATABASE()
--    AND table_name IN ('knows_account','knows_external_identity','knows_auth_session','knows_sms_code_log');
-- SELECT COUNT(*) AS backfilled_accounts FROM knows_account;
--
-- 回滚说明（如需回滚且确认无生产数据依赖，请先备份后人工执行）：
-- DROP TABLE IF EXISTS knows_sms_code_log;
-- DROP TABLE IF EXISTS knows_auth_session;
-- DROP TABLE IF EXISTS knows_external_identity;
-- DROP TABLE IF EXISTS knows_account;
