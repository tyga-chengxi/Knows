-- ============================================================
-- Knows M2 统一 AI Gateway 与成本台账增量脚本（待人工验证，不实际连库）
-- 决策依据：M2 执行计划（默认选项 M2-D1A/D2A/D3A/D4A）
-- 内容：
--   PART 1  新建 knows_ai_usage_ledger（每次物理尝试的 Token 与 micros 成本台账）
--   PART 2  新建 knows_ai_price_rule（版本化价格表）及默认价格种子
--   PART 3  新增后台权限点 knows:ai:usage:list 并仅授予 role 1(admin) / role 3(知识库运营管理员)
--   PART 4  执行后验证查询（只读）与注释态回滚说明
-- 前置依赖：已执行 knows_deploy_20260825.sql（sys_menu 含目录 2000，sys_role 含 1/3）
-- 幂等：建表 create table if not exists；种子与授权 insert ignore；权限点按 perms 守卫。
-- 注意：执行后 role 1/3 账号需重新登录或刷新权限以获取 knows:ai:usage:list。
-- 日期：2026-12-26
-- ============================================================

SET NAMES utf8mb4;


-- ################ PART 1/4 AI 调用计量与成本台账表（幂等） ################

create table if not exists knows_ai_usage_ledger (
    ledger_id bigint not null auto_increment comment '台账ID',
    turn_id bigint default null comment '关联回合ID（非对话调用可空）',
    task_id bigint default null comment '关联队列任务ID（可空）',
    session_id varchar(64) default '' comment '关联会话ID',
    user_id bigint default null comment '归属用户ID（可空）',
    capability varchar(32) not null comment '能力：chat/intent/summary/resume/weekly/embed/rerank',
    provider varchar(32) not null comment '供应商标识（dashscope/openai-compat等）',
    model varchar(64) not null comment '实际调用模型名',
    attempt_no int not null default 1 comment '逻辑调用内的物理尝试序号（从1开始）',
    prompt_tokens int not null default 0 comment '输入 Token 数',
    completion_tokens int not null default 0 comment '输出 Token 数',
    total_tokens int not null default 0 comment '总 Token 数',
    estimated tinyint(1) not null default 0 comment '是否估算值（0实报 1估算）',
    cost_micros bigint not null default 0 comment '本次成本（micros整数，1元=1000000）',
    price_version varchar(32) not null default '' comment '计费使用的价格版本',
    latency_ms int not null default 0 comment '总耗时（毫秒）',
    ttft_ms int default null comment '首字延迟TTFT（毫秒，仅流式）',
    status varchar(16) not null default 'SUCCEEDED' comment 'SUCCEEDED/FAILED/CANCELLED/DEGRADED',
    error_code varchar(64) default '' comment '失败错误码',
    trace_id varchar(64) default '' comment '追踪号',
    created_at datetime(3) not null default current_timestamp(3) comment '记录时间',
    primary key (ledger_id),
    key idx_ledger_created (created_at),
    key idx_ledger_turn (turn_id),
    key idx_ledger_user_created (user_id, created_at),
    key idx_ledger_provider_model (provider, model, created_at)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_general_ci comment='Knows AI 调用计量与成本台账表';


-- ################ PART 2/4 AI 模型版本化价格表与种子（幂等） ################

create table if not exists knows_ai_price_rule (
    rule_id bigint not null auto_increment comment '价格规则ID',
    provider varchar(32) not null comment '供应商标识',
    model varchar(64) not null comment '模型名',
    price_version varchar(32) not null comment '价格版本（如 2026-12）',
    input_micros_per_million bigint not null default 0 comment '每百万输入Token单价（micros，1元=1000000）',
    output_micros_per_million bigint not null default 0 comment '每百万输出Token单价（micros，1元=1000000）',
    currency varchar(8) not null default 'CNY' comment '币种',
    status char(1) not null default '0' comment '状态（0启用 1停用）',
    del_flag char(1) not null default '0' comment '删除标志（0存在 2删除）',
    create_by varchar(64) default '' comment '创建者',
    create_time datetime default current_timestamp comment '创建时间',
    update_by varchar(64) default '' comment '更新者',
    update_time datetime default current_timestamp on update current_timestamp comment '更新时间',
    remark varchar(500) default null comment '备注',
    primary key (rule_id),
    unique key uk_ai_price (provider, model, price_version)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_general_ci comment='Knows AI 模型版本化价格表';

-- 初始参考单价种子（单位：micros / 1M tokens；上线后按供应商账单通过新增 price_version 校准）
insert ignore into knows_ai_price_rule
    (provider, model, price_version, input_micros_per_million, output_micros_per_million, currency, status, del_flag, create_by, remark)
values
    ('dashscope', 'qwen-max', '2026-12', 2400000, 9600000, 'CNY', '0', '0', 'admin', 'M2 初始参考价'),
    ('dashscope', 'text-embedding-v3', '2026-12', 700000, 0, 'CNY', '0', '0', 'admin', 'M2 初始参考价'),
    ('dashscope', 'gte-rerank-v2', '2026-12', 500000, 0, 'CNY', '0', '0', 'admin', 'M2 初始参考价'),
    ('openai-compat', 'deepseek-chat', '2026-12', 2000000, 8000000, 'CNY', '0', '0', 'admin', 'M2 备用参考价');


-- ################ PART 3/4 权限点与角色授权（幂等，无同表锁定） ################

set @has_ai_usage_perm := (select count(*) from sys_menu where perms = 'knows:ai:usage:list');

insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select 'AI成本台账查询', 2000, 91, '', null, 0, 0, 'F', '0', '0', 'knows:ai:usage:list', '', 'admin', sysdate(), 'M2 统一AI网关用量与成本台账查询（仅管理员/运营）'
where @has_ai_usage_perm = 0;

-- 仅授予 role 1(admin) 与 role 3(知识库运营管理员)，绝不授予 role 4(访客) / role 5(普通求职用户)
insert ignore into sys_role_menu(role_id, menu_id)
select 1, menu_id from sys_menu where perms = 'knows:ai:usage:list';

insert ignore into sys_role_menu(role_id, menu_id)
select 3, menu_id from sys_menu where perms = 'knows:ai:usage:list';


-- ################ PART 4/4 执行后验证查询与回滚说明 ################
-- 验证查询（只读，人工核对）：
--   SHOW TABLES LIKE 'knows_ai_%';
--   SELECT provider, model, price_version, input_micros_per_million, output_micros_per_million FROM knows_ai_price_rule;
--   SELECT menu_id, menu_name, perms FROM sys_menu WHERE perms = 'knows:ai:usage:list';
--   SELECT rm.role_id, m.perms FROM sys_role_menu rm JOIN sys_menu m ON m.menu_id = rm.menu_id WHERE m.perms = 'knows:ai:usage:list';
--
-- 回滚语句（删表属不可逆，仅确认无业务数据并人工审批后单独执行）：
--   DELETE FROM sys_role_menu WHERE menu_id IN (SELECT menu_id FROM sys_menu WHERE perms = 'knows:ai:usage:list');
--   DELETE FROM sys_menu WHERE perms = 'knows:ai:usage:list';
--   DROP TABLE IF EXISTS knows_ai_usage_ledger;
--   DROP TABLE IF EXISTS knows_ai_price_rule;
