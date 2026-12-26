-- ============================================================
-- Knows M1 任务队列与 ShedLock 增量脚本（待人工验证，不实际连库）
-- 决策依据：M1 执行计划（默认选项 1A/2A/3A/4A）
-- 内容：
--   PART 1  新建队列与调度表：knows_task、knows_task_outbox、knows_task_attempt、shedlock
--           （全部 create table if not exists，幂等可重复执行）
--   PART 2  sys_job 清理：暂停 Knows 相关重复调度行（保留系统默认 job_id 1/2/3，不物理删除）
--   PART 3  执行后验证查询（只读，人工核对）
--   PART 4  回滚语句（注释态，删表/恢复 sys_job 属不可逆，按需人工确认后单独执行）
-- 前置依赖：已执行 knows_deploy_20260825.sql（sys_job 基础表与系统默认任务已存在）
-- 幂等：建表使用 create table if not exists；sys_job 仅更新 status <> '1' 的行，重复执行安全
-- 表设计说明：
--   - knows_task 为任务状态真源，uk_task_key 为幂等核心；
--   - knows_task_outbox 与业务写入同事务，Relay 负责 XADD 到 Redis Streams；
--   - knows_task_attempt 记录每次尝试，用于审计与去重证据；
--   - shedlock 与 ShedLock JdbcTemplateLockProvider(usingDbTime) 默认表结构对齐。
-- 日期：2026-12-26
-- ============================================================


-- ################ PART 1/4 新建 M1 队列表与 ShedLock 表（幂等） ################

create table if not exists knows_task (
    task_id bigint not null auto_increment comment '任务ID',
    task_key varchar(191) not null comment '幂等业务键',
    task_type varchar(64) not null comment '任务类型 RESUME_ANALYSIS/WEEKLY_REPORT',
    stream_key varchar(100) not null comment 'Redis Stream 键',
    biz_type varchar(32) default '' comment '业务类型',
    biz_id varchar(64) default '' comment '业务ID',
    user_id bigint default null comment '归属用户ID（可空）',
    payload text comment '任务载荷JSON（仅ID与业务键，禁止正文/密钥）',
    trace_id varchar(64) default '' comment '追踪号',
    status varchar(16) not null default 'QUEUED' comment 'QUEUED/RUNNING/RETRY_WAIT/SUCCEEDED/FAILED/CANCELLED',
    attempt_count int not null default 0 comment '已尝试次数',
    max_attempts int not null default 5 comment '最大尝试次数',
    next_visible_at datetime(3) default null comment '下次可见时间（延迟重试）',
    lease_owner varchar(100) default null comment '租约持有者（worker）',
    lease_expires_at datetime(3) default null comment '租约过期时间',
    last_error varchar(1000) default null comment '最近错误摘要',
    dlq_at datetime(3) default null comment '进入DLQ时间',
    del_flag char(1) not null default '0' comment '删除标志 0存在 2删除',
    create_by varchar(64) default '' comment '创建者',
    create_time datetime default current_timestamp comment '创建时间',
    update_by varchar(64) default '' comment '更新者',
    update_time datetime default current_timestamp on update current_timestamp comment '更新时间',
    remark varchar(500) default null comment '备注',
    primary key (task_id),
    unique key uk_task_key (task_key),
    key idx_task_status_visible (status, next_visible_at),
    key idx_task_lease (lease_expires_at),
    key idx_task_user (user_id),
    key idx_task_biz (biz_type, biz_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_general_ci comment='Knows 幂等任务表';

create table if not exists knows_task_outbox (
    outbox_id bigint not null auto_increment comment 'Outbox ID',
    task_id bigint not null comment '任务ID',
    task_key varchar(191) not null comment '任务幂等键',
    stream_key varchar(100) not null comment '目标 Redis Stream 键',
    event_type varchar(16) not null default 'ENQUEUE' comment 'ENQUEUE/RETRY',
    payload text comment '完整消息信封JSON（taskId/taskKey/taskType/traceId/attemptNo）',
    status varchar(16) not null default 'NEW' comment 'NEW/PUBLISHED/FAILED',
    retry_count int not null default 0 comment 'Relay 投递重试次数',
    available_at datetime(3) not null default current_timestamp(3) comment '下次可投递时间',
    published_at datetime(3) default null comment '投递成功时间',
    last_error varchar(500) default null comment '最近投递错误',
    del_flag char(1) not null default '0' comment '删除标志 0存在 2删除',
    create_by varchar(64) default '' comment '创建者',
    create_time datetime default current_timestamp comment '创建时间',
    update_by varchar(64) default '' comment '更新者',
    update_time datetime default current_timestamp on update current_timestamp comment '更新时间',
    remark varchar(500) default null comment '备注',
    primary key (outbox_id),
    key idx_outbox_pending (status, available_at),
    key idx_outbox_task (task_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_general_ci comment='Knows 任务 Outbox 表';

create table if not exists knows_task_attempt (
    attempt_id bigint not null auto_increment comment '尝试ID',
    task_id bigint not null comment '任务ID',
    attempt_no int not null comment '尝试序号（从1开始）',
    worker_id varchar(100) default '' comment '执行 worker 标识',
    status varchar(16) not null default 'RUNNING' comment 'RUNNING/SUCCEEDED/FAILED',
    started_at datetime(3) not null default current_timestamp(3) comment '开始时间',
    finished_at datetime(3) default null comment '结束时间',
    error_msg varchar(1000) default null comment '失败错误摘要',
    trace_id varchar(64) default '' comment '追踪号',
    create_by varchar(64) default '' comment '创建者',
    create_time datetime default current_timestamp comment '创建时间',
    update_by varchar(64) default '' comment '更新者',
    update_time datetime default current_timestamp on update current_timestamp comment '更新时间',
    remark varchar(500) default null comment '备注',
    primary key (attempt_id),
    unique key uk_task_attempt (task_id, attempt_no),
    key idx_attempt_task (task_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_general_ci comment='Knows 任务尝试审计表';

create table if not exists shedlock (
    name varchar(64) not null,
    lock_until timestamp(3) not null,
    locked_at timestamp(3) not null,
    locked_by varchar(255) not null,
    primary key (name)
) engine=InnoDB default charset=utf8mb4 comment='ShedLock 定时任务互斥锁表';


-- ################ PART 2/4 sys_job 清理（幂等、非破坏） ################
-- 执行前先人工确认现状（只读）：
--   SELECT job_id, job_name, invoke_target, status FROM sys_job;
--
-- 说明：仅暂停 Knows 相关的重复调度行（RuoYi 约定 status=1 为暂停），保留系统默认 job_id 1/2/3；
--       M1 调度真源统一为 @Scheduled + ShedLock，不启用 Quartz sys_job 执行。
--       若目标库无此类行则影响 0 行；已暂停的行不会重复追加 remark。
UPDATE sys_job
SET status = '1',
    remark = CONCAT(IFNULL(remark, ''), ' [M1 暂停: Knows 调度已由 @Scheduled+ShedLock 独占]')
WHERE job_id NOT IN (1, 2, 3)
  AND (
      invoke_target LIKE 'knowsNotifyTask.%'
      OR invoke_target LIKE 'knows%Task.%'
      OR invoke_target IN ('asrTempFileCleanTask.cleanExpiredFiles', 'sessionArchiveTask.archiveIdleSessions')
  )
  AND status <> '1';


-- ################ PART 3/4 执行后验证查询（只读） ################
-- 1) 确认 4 张新表已存在（预期返回 knows_task / knows_task_outbox / knows_task_attempt / shedlock）
--    SHOW TABLES LIKE 'knows_task%';
--    SHOW TABLES LIKE 'shedlock';
--
-- 2) 确认 knows_task 关键索引（预期含 uk_task_key / idx_task_status_visible / idx_task_lease / idx_task_user / idx_task_biz）
--    SHOW INDEX FROM knows_task;
--
-- 3) 确认 knows_task_outbox 关键索引（预期含 idx_outbox_pending / idx_outbox_task）
--    SHOW INDEX FROM knows_task_outbox;
--
-- 4) 确认 shedlock 表结构（4 列：name / lock_until / locked_at / locked_by）
--    SHOW CREATE TABLE shedlock;
--
-- 5) 确认 sys_job 状态（系统默认 1/2/3 保持原样，Knows 重复项已置 status='1'）
--    SELECT job_id, job_name, invoke_target, status, remark FROM sys_job ORDER BY job_id;


-- ################ PART 4/4 回滚语句（按需人工确认后单独执行，不自动执行） ################
-- 警告：DROP TABLE 会丢失任务/Outbox/尝试记录与 ShedLock 锁数据，属不可逆操作；执行前必须备份并确认无业务依赖。
-- 恢复 sys_job 的 Knows 重复项为启用（仅当确认需要恢复 Quartz 调度且不会与 @Scheduled 重复时）：
-- UPDATE sys_job
-- SET status = '0',
--     remark = REPLACE(IFNULL(remark, ''), ' [M1 暂停: Knows 调度已由 @Scheduled+ShedLock 独占]', '')
-- WHERE job_id NOT IN (1, 2, 3)
--   AND remark LIKE '%[M1 暂停: Knows 调度已由 @Scheduled+ShedLock 独占]%';
--
-- DROP TABLE IF EXISTS knows_task_attempt;
-- DROP TABLE IF EXISTS knows_task_outbox;
-- DROP TABLE IF EXISTS knows_task;
-- DROP TABLE IF EXISTS shedlock;
