-- ============================================================
-- Knows 消息通知增量脚本（待人工验证，不实际连库）
-- 内容：
--   PART 1  knows_notify_setting 用户通知开关（opt-in，默认全关）
--   PART 2  knows_weekly_report 周报（唯一键 = 一周一次的发信抢占点）
--   PART 3  knows_notify_log 通知发送日志（占位防重 + 站内可查 + 失败重试计数）
--   PART 4  knows_job_application 补 last_remind_at（提醒节流）+ next_date 索引
--   PART 5  菜单与按钮权限（我的周报）+ 通知设置权限点 + 角色授权
--   PART 6  执行后验证 SQL
-- 前置依赖：PART 4 依赖 ④ knows_resume_application_20260914.sql 建的 knows_job_application
-- 幂等：建表 if not exists；补列逐列判断；菜单按「先查存在性到变量再插入」守卫；授权 insert ignore
-- 用法：整段一次执行（会话变量需在同一会话内连续执行）
-- 日期：2026-09-16（2026-09-29 修订：补表存在性守卫 + 菜单守卫改为变量判定，避免同表 INSERT...SELECT 加锁）
-- ============================================================


-- ################ PART 1/6 用户通知开关 ################
-- opt-in：默认全部关闭，用户主动开启后才发信；开关入口在「个人中心 → 消息通知」
-- 收件邮箱：优先 email_override，为空则用 sys_user.email
-- ============================================================
create table if not exists knows_notify_setting (
  setting_id              bigint(20)      not null auto_increment  comment '设置ID',
  user_id                 bigint(20)      not null                 comment '归属用户ID',
  weekly_enabled          char(1)         default '0'              comment '周报开关（0关 1开）',
  reminder_enabled        char(1)         default '0'              comment '投递跟进提醒开关（0关 1开）',
  reminder_interval_days  int(11)         default 2                comment '同一投递的提醒间隔天数（默认2）',
  idle_days_threshold     int(11)         default 4                comment '投递状态停滞多少天后纳入提醒（默认4）',
  email_override          varchar(100)    default ''               comment '收件邮箱覆盖（空=用 sys_user.email）',
  status                  char(1)         default '0'              comment '状态（0正常 1停用）',
  del_flag                char(1)         default '0'              comment '删除标志（0存在 2删除）',
  create_by               varchar(64)     default ''               comment '创建者',
  create_time             datetime                                 comment '创建时间',
  update_by               varchar(64)     default ''               comment '更新者',
  update_time             datetime                                 comment '更新时间',
  remark                  varchar(500)    default null             comment '备注',
  primary key (setting_id),
  unique key uk_ns_user (user_id)
) engine=innodb auto_increment=100 comment = '用户消息通知设置表';


-- ################ PART 2/6 周报复盘 ################
-- 唯一键 (user_id, week_key) = 「一周只发一次」的发信抢占点：重复触发时插入失败即跳过
-- status：0生成中 1已生成 2生成失败 3无数据跳过；email_status：0未发 1已发 2发送失败 3通道未配置
-- ============================================================
create table if not exists knows_weekly_report (
  report_id       bigint(20)      not null auto_increment    comment '周报ID',
  user_id         bigint(20)      not null                   comment '归属用户ID',
  week_key        varchar(16)     not null                   comment '周标识（ISO 周，如 2026-W38）',
  week_start      date            default null               comment '本周一日期',
  week_end        date            default null               comment '本周日日期',
  stat_json       text                                       comment '本周统计快照（面试场次/评分/投递进展等）',
  report          longtext                                   comment 'AI 复盘报告（Markdown）',
  status          char(1)         default '0'                comment '生成状态（0生成中 1已生成 2失败 3无数据跳过）',
  email_status    char(1)         default '0'                comment '邮件状态（0未发 1已发 2发送失败 3通道未配置）',
  error_msg       varchar(500)    default null               comment '失败原因',
  token_usage     int(11)         default null               comment '消耗token数',
  model_name      varchar(50)     default ''                 comment '生成模型',
  del_flag        char(1)         default '0'                comment '删除标志（0存在 2删除）',
  create_by       varchar(64)     default ''                 comment '创建者',
  create_time     datetime                                   comment '创建时间',
  update_by       varchar(64)     default ''                 comment '更新者',
  update_time     datetime                                   comment '更新时间',
  remark          varchar(500)    default null               comment '备注',
  primary key (report_id),
  unique key uk_wr_user_week (user_id, week_key),
  key idx_wr_user_time (user_id, week_start)
) engine=innodb auto_increment=100 comment = '用户周报复盘表';


-- ################ PART 3/6 通知发送日志 ################
-- 一个表承担三件事：
--   ① 发信占位防重（唯一键 user_id+notify_type+biz_key：先插入占位再发信，插入冲突即说明本轮已发/在发）
--   ② 站内可查（「我的周报 → 提醒记录」页签直接读本表）
--   ③ 失败重试计数（attempt 超上限不再重试，避免无限重试刷爆 SMTP）
-- 与 soul_chat 的差异：那边只有 log.info、且是"发送成功才标记"，多实例下会重复发信；这里先占位后发送。
-- ============================================================
create table if not exists knows_notify_log (
  log_id          bigint(20)      not null auto_increment    comment '日志ID',
  user_id         bigint(20)      not null                   comment '归属用户ID',
  notify_type     char(1)         not null                   comment '通知类型（0投递跟进提醒 1周报）',
  biz_key         varchar(64)     not null                   comment '业务键（提醒=yyyy-MM-dd；周报=yyyy-Www）',
  biz_id          varchar(64)     default null               comment '关联业务ID（周报=report_id）',
  title           varchar(200)    default ''                 comment '邮件主题（截断）',
  summary         varchar(500)    default ''                 comment '内容摘要（站内展示用）',
  target_count    int(11)         default 0                  comment '涉及条数（提醒=待跟进投递数）',
  status          char(1)         default '0'                comment '状态（0占位中 1已发送 2发送失败 3通道未配置 4跳过无数据）',
  attempt         int(11)         default 0                  comment '尝试次数（含失败重试）',
  email           varchar(100)    default ''                 comment '收件邮箱',
  sent_at         datetime        default null               comment '发送成功时间',
  error_msg       varchar(500)    default null               comment '失败原因',
  create_time     datetime                                   comment '创建时间',
  update_time     datetime                                   comment '更新时间',
  primary key (log_id),
  unique key uk_nl_dedup (user_id, notify_type, biz_key),
  key idx_nl_user_time (user_id, create_time)
) engine=innodb auto_increment=100 comment = '消息通知发送日志表';


-- ################ PART 4/6 投递记录补提醒节流列 ################
-- last_remind_at：同一投递的提醒间隔控制（≥ reminder_interval_days 天才再次纳入提醒）
--                 用"时间戳 + 间隔判断"而不是 cron 的每 2 天（后者在月界会出现 1 天或 3 天间隔）
-- ⚠️ 前置依赖：本 PART 改的是 knows_job_application，它由 ④ knows_resume_application_20260914.sql 创建。
--    注意：下面的 information_schema 判断只检查「列是否存在」，**不能**发现「表不存在」——
--    表不存在时列自然也不存在，脚本会去拼 ALTER，然后 execute 才报 "Table doesn't exist"（具有误导性）。
--    所以这里先显式判断表是否存在，缺表就跳过并打印提示（不再抛错）。
-- ============================================================
set @db = database();

set @has_app_table = (select count(*) from information_schema.tables
                       where table_schema=@db and table_name='knows_job_application');

set @ddl = if(@has_app_table=0,
  'select ''[跳过] knows_job_application 不存在，请先执行 ④ knows_resume_application_20260914.sql'' as notice',
  if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_job_application' and column_name='last_remind_at')=0,
     'alter table knows_job_application add column last_remind_at datetime null comment ''最近一次提醒发送时间（提醒节流用）''',
     'select ''skip last_remind_at'''));
prepare st from @ddl; execute st; deallocate prepare st;

-- next_date 上的索引：提醒任务按"未终结 + 有跟进日期"扫描，原表只有 (user_id,status)/(user_id,apply_date) 索引
set @ddl = if(@has_app_table=0,
  'select ''[跳过] 同上：knows_job_application 不存在'' as notice',
  if((select count(*) from information_schema.statistics where table_schema=@db and table_name='knows_job_application' and index_name='idx_kja_next_date')=0,
     'alter table knows_job_application add key idx_kja_next_date (next_date, del_flag)',
     'select ''skip idx_kja_next_date'''));
prepare st from @ddl; execute st; deallocate prepare st;


-- ################ PART 5/6 菜单与权限 ################
-- ① 子菜单（C）：我的周报
-- ⚠️ 守卫不用「insert into sys_menu ... left join sys_menu」（同表 INSERT...SELECT 会加锁，
--    客户端把整个文件放一个事务里执行时易报 Lock wait timeout）。改为先查存在性到变量再插入。
-- ============================================================
set @has_report_menu = (select count(*) from sys_menu where parent_id = 2000 and path = 'report');

insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select '我的周报', 2000, 9, 'report', 'knows/report/index', 0, 0, 'C', '0', '0', 'knows:report:list', 'DataAnalysis', 'admin', sysdate(), '每周面试与投递复盘（邮件同步）'
where @has_report_menu = 0;

set @m_report      = (select menu_id from sys_menu where parent_id = 2000 and path = 'report');
set @m_application = (select menu_id from sys_menu where parent_id = 2000 and path = 'application');

-- ② 周报按钮
set @has_report_btns = (select count(*) from sys_menu where parent_id = @m_report and perms like 'knows:report:%');
insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select b.menu_name, @m_report, b.order_num, '', null, 0, 0, 'F', '0', '0', b.perms, '', 'admin', sysdate(), ''
from (
    select '周报查询' menu_name, 1 order_num, 'knows:report:query' perms union all
    select '周报重生成', 2, 'knows:report:regenerate'
) b
where @has_report_btns = 0 and @m_report is not null;

-- ③ 通知设置权限点（入口在「个人中心 → 消息通知」，不挂独立菜单，但权限点必须存在才能授权）
set @has_notify_btns = (select count(*) from sys_menu where parent_id = @m_application and perms like 'knows:notify:%');
insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select b.menu_name, @m_application, b.order_num, '', null, 0, 0, 'F', '0', '0', b.perms, '', 'admin', sysdate(), ''
from (
    select '通知设置查询' menu_name, 8 order_num, 'knows:notify:query' perms union all
    select '通知设置修改', 9, 'knows:notify:edit'
) b
where @has_notify_btns = 0 and @m_application is not null;

-- ④ 角色授权
-- 知识库运营管理员(3)：全部 Knows 菜单与按钮
insert ignore into sys_role_menu(role_id, menu_id)
select 3, menu_id from sys_menu
where menu_id = 2000
   or parent_id = 2000
   or parent_id in (select menu_id from sys_menu where parent_id = 2000);

-- 普通求职用户(5)：追加「我的周报」及其按钮 + 通知设置（求职者的个人通知，必须能自助开关）
insert ignore into sys_role_menu(role_id, menu_id)
select 5, menu_id from sys_menu
where (parent_id = 2000 and path = 'report')
   or (parent_id = @m_report and perms in ('knows:report:query', 'knows:report:regenerate'))
   or (parent_id = @m_application and perms in ('knows:notify:query', 'knows:notify:edit'));


-- ################ PART 6/6 执行后验证 ################
-- 1) 新表（预期 3 行）
--    SELECT table_name, table_comment FROM information_schema.tables
--    WHERE table_schema=DATABASE()
--      AND table_name IN ('knows_notify_setting','knows_weekly_report','knows_notify_log');
--
-- 2) 投递表补列与索引（预期各 1 行）
--    SELECT column_name FROM information_schema.columns
--    WHERE table_schema=DATABASE() AND table_name='knows_job_application' AND column_name='last_remind_at';
--    SELECT index_name FROM information_schema.statistics
--    WHERE table_schema=DATABASE() AND table_name='knows_job_application' AND index_name='idx_kja_next_date';
--
-- 3) 菜单与按钮（预期 1 个 C + 4 个 F）
--    SELECT menu_id, menu_name, parent_id, path, component, perms FROM sys_menu
--    WHERE (parent_id=2000 AND path='report') OR perms LIKE 'knows:report:%' OR perms LIKE 'knows:notify:%';
--
-- 4) 授权（role5 应含 我的周报 + 2 周报按钮 + 2 通知按钮）
--    SELECT r.role_id, m.menu_name, m.perms FROM sys_role_menu r JOIN sys_menu m ON m.menu_id=r.menu_id
--    WHERE r.role_id=5 AND (m.perms LIKE 'knows:report:%' OR m.perms LIKE 'knows:notify:%' OR m.path='report');
--
-- 5) 开一次通知设置后（个人中心 → 消息通知 → 保存），确认设置落库
--    SELECT user_id, weekly_enabled, reminder_enabled, reminder_interval_days, idle_days_threshold, email_override
--    FROM knows_notify_setting;
--
-- 6) 发信记录（提醒/周报各跑一轮后）
--    SELECT log_id, user_id, notify_type, biz_key, status, attempt, email, sent_at, error_msg
--    FROM knows_notify_log ORDER BY log_id DESC LIMIT 20;
-- ============================================================
