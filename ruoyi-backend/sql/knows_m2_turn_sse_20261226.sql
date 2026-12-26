-- ============================================================
-- Knows M2 回合任务化与可续传 SSE 事件表增量脚本（待人工验证，不实际连库）
-- 决策依据：M2 执行计划（默认选项 M2-D2A）
-- 内容：
--   PART 1  新建 knows_chat_turn（回合状态真源 + 幂等键 + 同会话单活跃锁列）
--   PART 2  新建 knows_turn_event（回合事件检查点与终态持久化，支持断线续传与轮询）
--   PART 3  knows_chat_record 补列 turn_id / citations_json 及索引 idx_chat_record_turn
--   PART 4  执行后验证查询（只读）与注释态回滚说明
-- 前置依赖：已执行 knows_deploy_20260825.sql（knows_chat_record 基础表已存在）
-- 幂等：建表 create table if not exists；补列与索引均先查 information_schema 判存在，重复执行安全。
-- 日期：2026-12-26
-- ============================================================

SET NAMES utf8mb4;


-- ################ PART 1/4 回合状态表 knows_chat_turn（幂等） ################

create table if not exists knows_chat_turn (
    turn_id bigint not null auto_increment comment '回合ID',
    session_id varchar(64) not null comment '所属会话ID',
    user_id bigint not null comment '归属用户ID（仅本人可见）',
    idempotency_key varchar(64) not null comment '客户端幂等键（同会话唯一）',
    active_session_lock varchar(64) default null comment '活跃回合锁：仅QUEUED/RUNNING存session_id，终态置NULL',
    retry_of_turn_id bigint default null comment '重试来源回合ID（可空）',
    round_num int default null comment '落库轮次号',
    user_content text not null comment '本轮用户输入',
    intent varchar(16) default null comment '识别意图（ANSWER/SKIP/REASK/HINT/CHITCHAT/END）',
    intent_source varchar(16) default null comment '意图来源（rule/length/llm/fallback）',
    intent_ms int default null comment '意图识别耗时（毫秒）',
    status varchar(16) not null default 'QUEUED' comment 'QUEUED/RUNNING/SUCCEEDED/FAILED/CANCELLED',
    cancel_requested tinyint(1) not null default 0 comment '是否已请求协作取消（0否 1是）',
    last_seq int not null default 0 comment '已发布最大事件序号',
    assistant_content mediumtext comment '最终回复正文（已剥离评分块）',
    record_id bigint default null comment '关联 knows_chat_record.record_id',
    question_score decimal(4,1) default null comment '单题评分（仅ANSWER轮）',
    suggestion varchar(500) default null comment '单题建议（仅ANSWER轮）',
    citations_json text comment 'RAG命中引用JSON数组',
    quota_settled tinyint(1) not null default 0 comment '配额是否已终态结算（0未结算 1已结算）',
    error_code varchar(64) default null comment '终态失败错误码',
    error_msg varchar(500) default null comment '终态失败可读说明',
    trace_id varchar(64) default '' comment '追踪号',
    started_at datetime(3) default null comment '开始执行时间',
    finished_at datetime(3) default null comment '终态完成时间',
    del_flag char(1) not null default '0' comment '删除标志（0存在 2删除）',
    create_by varchar(64) default '' comment '创建者',
    create_time datetime default current_timestamp comment '创建时间',
    update_by varchar(64) default '' comment '更新者',
    update_time datetime default current_timestamp on update current_timestamp comment '更新时间',
    remark varchar(500) default null comment '备注',
    primary key (turn_id),
    unique key uk_turn_session_idemp (session_id, idempotency_key),
    unique key uk_turn_active_session (active_session_lock),
    key idx_turn_session_created (session_id, create_time),
    key idx_turn_user (user_id),
    key idx_turn_status (status)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_general_ci comment='Knows AI 对话回合表';


-- ################ PART 2/4 回合事件检查点表 knows_turn_event（幂等） ################

create table if not exists knows_turn_event (
    event_id bigint not null auto_increment comment '事件ID',
    turn_id bigint not null comment '所属回合ID',
    seq int not null comment '回合内单调递增序号（从1开始）',
    event_type varchar(32) not null comment 'turn.started/intent/citation/delta/score/usage/error/done',
    schema_version int not null default 1 comment '事件协议版本',
    payload_json mediumtext not null comment '事件载荷JSON',
    created_at datetime(3) not null default current_timestamp(3) comment '写入时间',
    primary key (event_id),
    unique key uk_turn_event_seq (turn_id, seq),
    key idx_turn_event_created (created_at)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_general_ci comment='Knows AI 回合事件表（断线续传与轮询持久化）';


-- ################ PART 3/4 knows_chat_record 补列 turn_id / citations_json（幂等） ################

SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knows_chat_record'
      AND COLUMN_NAME = 'turn_id'
);
SET @ddl := IF(@col_exists = 0,
    'ALTER TABLE knows_chat_record ADD COLUMN turn_id bigint DEFAULT NULL COMMENT ''关联回合ID（M2）''',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knows_chat_record'
      AND COLUMN_NAME = 'citations_json'
);
SET @ddl := IF(@col_exists = 0,
    'ALTER TABLE knows_chat_record ADD COLUMN citations_json text DEFAULT NULL COMMENT ''RAG引用JSON（M2）''',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @idx_exists := (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knows_chat_record'
      AND INDEX_NAME = 'idx_chat_record_turn'
);
SET @ddl := IF(@idx_exists = 0,
    'ALTER TABLE knows_chat_record ADD KEY idx_chat_record_turn (turn_id)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;


-- ################ PART 4/4 执行后验证查询与回滚说明 ################
-- 验证查询（只读，人工核对）：
--   SHOW TABLES LIKE 'knows_chat_turn';
--   SHOW TABLES LIKE 'knows_turn_event';
--   SHOW INDEX FROM knows_chat_turn;
--   SHOW COLUMNS FROM knows_chat_record WHERE Field IN ('turn_id', 'citations_json');
--
-- 回滚语句（删表/删列属不可逆，仅确认无业务数据并人工审批后单独执行）：
--   DROP TABLE IF EXISTS knows_turn_event;
--   DROP TABLE IF EXISTS knows_chat_turn;
--   -- knows_chat_record 补列保持可空兼容，原则上不建议删列。
