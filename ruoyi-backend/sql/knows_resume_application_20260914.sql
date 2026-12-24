-- ============================================================
-- Knows 简历智能分析 + 秋招投递日志 增量脚本（待人工验证，不实际连库）
-- 内容：
--   PART 1  新表 4 张：knows_resume / knows_resume_analysis
--                     knows_job_application / knows_job_application_event
--   PART 2  knows_interview_session 补 2 个简历快照列（幂等）
--   PART 3  字典种子 3 组：knows_analysis_status / knows_apply_channel / knows_apply_status
--   PART 4  Knows 菜单与按钮权限 + 角色授权（parent_id=2000 自增ID，幂等）
--   PART 5  执行后验证 SQL
-- 幂等：建表用 if not exists；补列逐列判断「存在则跳过」；字典/菜单按业务键 left join 守卫；
--       授权用 insert ignore。重复执行安全。
-- 用法：在数据库工具中选中本文件整段一次执行
--       （set/prepare/execute/deallocate 需在同一会话内连续执行）
-- 日期：2026-09-14
-- ============================================================


-- ################ PART 1/5 新表 ################
-- ============================================================
-- 1、简历表（原文件私有目录落盘 + 解析全文入库）
--    注意：原文件存 knows.resume.storePath 私有目录，**不在** /profile 公共静态目录下，
--          仅通过带鉴权的下载接口读取（简历含手机号等个人信息）。
-- ============================================================
create table if not exists knows_resume (
  resume_id           bigint(20)      not null auto_increment    comment '简历ID',
  user_id             bigint(20)      not null                   comment '归属用户ID（服务端强制赋值）',
  resume_name         varchar(100)    not null                   comment '简历展示名（默认取原文件名）',
  file_name           varchar(255)    default ''                 comment '原始文件名',
  file_path           varchar(255)    default ''                 comment '存储相对路径（私有目录下，形如 2026/09/14/uuid.pdf）',
  file_type           varchar(10)     default ''                 comment '文件类型（pdf/docx/txt/md）',
  file_size           bigint(20)      default 0                  comment '文件大小（字节）',
  raw_text            longtext                                   comment '解析后简历全文（供重新分析复用，免二次上传）',
  text_length         int(11)         default 0                  comment '解析文本字符数',
  del_flag            char(1)         default '0'                comment '删除标志（0存在 2删除）',
  create_by           varchar(64)     default ''                 comment '创建者',
  create_time         datetime                                   comment '创建时间',
  update_by           varchar(64)     default ''                 comment '更新者',
  update_time         datetime                                   comment '更新时间',
  remark              varchar(500)    default null               comment '备注',
  primary key (resume_id),
  key idx_kr_user (user_id, del_flag)
) engine=innodb auto_increment=100 comment = '简历表';

-- ============================================================
-- 2、简历分析表（一次分析一行，可对同一份简历多次分析，保留历史，列表取最新）
-- ============================================================
create table if not exists knows_resume_analysis (
  analysis_id         bigint(20)      not null auto_increment    comment '分析ID',
  resume_id           bigint(20)      not null                   comment '简历ID',
  user_id             bigint(20)      not null                   comment '归属用户ID（冗余，便于行级过滤）',
  target_career_id    bigint(20)      default null               comment '目标岗位方向（职业ID，可空）',
  target_jd           text                                       comment '目标岗位JD原文（可空，用于匹配度分析）',
  status              char(1)         default '0'                comment '状态（0解析中 1已生成 2失败）',
  score               decimal(3,1)    default null               comment '简历综合评分（1~10，一位小数）',
  report              longtext                                   comment 'Markdown 体检报告',
  skill_tags          varchar(500)    default ''                 comment '技能标签（逗号分隔）',
  error_msg           varchar(500)    default null               comment '失败原因（status=2时）',
  model_name          varchar(50)     default ''                 comment '生成模型（如 qwen-max）',
  token_usage         int(11)         default null               comment '本次消耗token数',
  del_flag            char(1)         default '0'                comment '删除标志（0存在 2删除）',
  create_by           varchar(64)     default ''                 comment '创建者',
  create_time         datetime                                   comment '创建时间',
  update_by           varchar(64)     default ''                 comment '更新者',
  update_time         datetime                                   comment '更新时间',
  remark              varchar(500)    default null               comment '备注',
  primary key (analysis_id),
  key idx_kra_resume (resume_id, del_flag),
  key idx_kra_user (user_id, del_flag)
) engine=innodb auto_increment=100 comment = '简历分析表（Markdown报告+评分+技能标签）';

-- ============================================================
-- 3、秋招投递日志表
-- ============================================================
create table if not exists knows_job_application (
  application_id      bigint(20)      not null auto_increment    comment '投递记录ID',
  user_id             bigint(20)      not null                   comment '归属用户ID（服务端强制赋值）',
  company_name        varchar(100)    not null                   comment '公司名称',
  position_name       varchar(100)    default ''                 comment '投递岗位',
  city                varchar(50)     default ''                 comment '工作城市',
  channel             char(1)         default '0'                comment '投递渠道（字典 knows_apply_channel）',
  status              char(1)         default '0'                comment '进度状态（字典 knows_apply_status，0已投递）',
  apply_date          date            default null               comment '投递日期',
  salary_range        varchar(50)     default ''                 comment '薪资范围（如 20k-30k）',
  job_link            varchar(500)    default ''                 comment '岗位链接',
  jd_text             text                                       comment '岗位JD原文',
  resume_id           bigint(20)      default null               comment '关联简历ID（可空）',
  next_action         varchar(200)    default ''                 comment '下一步动作（如 准备二面）',
  next_date           date            default null               comment '跟进/下一节点日期',
  del_flag            char(1)         default '0'                comment '删除标志（0存在 2删除）',
  create_by           varchar(64)     default ''                 comment '创建者',
  create_time         datetime                                   comment '创建时间',
  update_by           varchar(64)     default ''                 comment '更新者',
  update_time         datetime                                   comment '更新时间',
  remark              varchar(500)    default null               comment '备注',
  primary key (application_id),
  key idx_kja_user_status (user_id, status, del_flag),
  key idx_kja_user_date (user_id, apply_date)
) engine=innodb auto_increment=100 comment = '秋招投递日志表';

-- ============================================================
-- 4、投递进度事件表（状态时间线）
--    创建记录写一条（from_status=null）；状态变更写一条；手动补记进度写一条（to_status=null）
-- ============================================================
create table if not exists knows_job_application_event (
  event_id            bigint(20)      not null auto_increment    comment '事件ID',
  application_id      bigint(20)      not null                   comment '投递记录ID',
  user_id             bigint(20)      not null                   comment '归属用户ID（冗余，便于行级过滤）',
  from_status         char(1)         default null               comment '变更前状态（创建/备注类事件为null）',
  to_status           char(1)         default null               comment '变更后状态（备注类事件为null）',
  event_date          date            default null               comment '事件日期',
  note                varchar(500)    default ''                 comment '事件备注',
  del_flag            char(1)         default '0'                comment '删除标志（0存在 2删除）',
  create_by           varchar(64)     default ''                 comment '创建者',
  create_time         datetime                                   comment '创建时间',
  update_by           varchar(64)     default ''                 comment '更新者',
  update_time         datetime                                   comment '更新时间',
  remark              varchar(500)    default null               comment '备注',
  primary key (event_id),
  key idx_kjae_app (application_id, del_flag)
) engine=innodb auto_increment=100 comment = '投递进度事件表（状态时间线）';


-- ################ PART 2/5 会话表补简历快照列（幂等） ################
-- 说明：createSession 时把简历摘要快照入库，AI 异步线程只读快照（不依赖安全上下文）。
--       不指定 after，避免依赖既有列顺序；重复执行自动跳过。
set @db = database();

-- resume_id：关联简历ID（快照）
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='resume_id')=0,
  'alter table knows_interview_session add column resume_id bigint(20) null comment ''关联简历ID（快照）''', 'select ''skip resume_id''');
prepare st from @ddl; execute st; deallocate prepare st;

-- resume_summary：简历摘要（快照，注入角色 Prompt 用，≤1200字）
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='resume_summary')=0,
  'alter table knows_interview_session add column resume_summary varchar(2000) null comment ''简历摘要（快照，注入Prompt用）''', 'select ''skip resume_summary''');
prepare st from @ddl; execute st; deallocate prepare st;


-- ################ PART 3/5 字典种子（幂等） ################
-- ============================================================
-- ① 字典类型（按 dict_type 守卫）
-- ============================================================
insert into sys_dict_type(dict_name, dict_type, status, create_by, create_time, update_by, update_time, remark)
select t.dict_name, t.dict_type, '0', 'admin', sysdate(), '', null, t.remark
from (
    select '简历分析状态' dict_name, 'knows_analysis_status' dict_type, '简历智能分析状态' remark union all
    select '投递渠道',    'knows_apply_channel', '秋招投递渠道' union all
    select '投递进度',    'knows_apply_status',  '秋招投递进度状态（漏斗）'
) t
left join sys_dict_type d on d.dict_type = t.dict_type
where d.dict_id is null;

-- ============================================================
-- ② 字典数据（按 (dict_type, dict_value) 守卫）
-- ============================================================
insert into sys_dict_data(dict_sort, dict_label, dict_value, dict_type, css_class, list_class, is_default, status, create_by, create_time, update_by, update_time, remark)
select t.dict_sort, t.dict_label, t.dict_value, t.dict_type, '', t.list_class, t.is_default, '0', 'admin', sysdate(), '', null, t.remark
from (
    -- 简历分析状态
    select 1 dict_sort, '解析中' dict_label, '0' dict_value, 'knows_analysis_status' dict_type, 'primary' list_class, 'Y' is_default, 'AI生成中' remark union all
    select 2, '已生成', '1', 'knows_analysis_status', 'success', 'N', '报告已生成' union all
    select 3, '失败',   '2', 'knows_analysis_status', 'danger',  'N', '生成失败可重试' union all
    -- 投递渠道
    select 1, '官网',      '0', 'knows_apply_channel', 'primary', 'Y', '公司官网投递' union all
    select 2, '内推',      '1', 'knows_apply_channel', 'success', 'N', '内推码/内部推荐' union all
    select 3, 'BOSS直聘',  '2', 'knows_apply_channel', 'warning', 'N', 'BOSS直聘' union all
    select 4, '牛客',      '3', 'knows_apply_channel', 'info',    'N', '牛客网' union all
    select 5, '猎聘',      '4', 'knows_apply_channel', '',        'N', '猎聘网' union all
    select 6, '其他',      '5', 'knows_apply_channel', '',        'N', '其他渠道' union all
    -- 投递进度（顺序即漏斗阶段）
    select 1, '已投递', '0', 'knows_apply_status', 'primary', 'Y', '简历已提交' union all
    select 2, '笔试',   '1', 'knows_apply_status', 'warning', 'N', '笔试邀约/待笔试' union all
    select 3, '一面',   '2', 'knows_apply_status', 'warning', 'N', '技术一面' union all
    select 4, '二面',   '3', 'knows_apply_status', 'warning', 'N', '技术二面' union all
    select 5, '三面',   '4', 'knows_apply_status', 'warning', 'N', '技术三面/交叉面' union all
    select 6, 'HR面',   '5', 'knows_apply_status', 'info',    'N', 'HR 面试' union all
    select 7, 'Offer',  '6', 'knows_apply_status', 'success', 'N', '已收到 offer' union all
    select 8, '已挂',   '7', 'knows_apply_status', 'danger',  'N', '流程终止/未通过' union all
    select 9, '已放弃', '8', 'knows_apply_status', '',        'N', '本人放弃该流程'
) t
left join sys_dict_data d on d.dict_type = t.dict_type and d.dict_value = t.dict_value
where d.dict_code is null;


-- ################ PART 4/5 Knows 菜单与授权（幂等） ################
-- 说明：复用 parent_id=2000「Knows 面试」目录；子菜单/按钮自增ID，
--       分别按 (parent_id,path) 与 (parent_id,perms) 守卫；role_menu 用 insert ignore。
-- ============================================================
-- ① 子菜单（C）
-- ⚠️ 不用「insert into sys_menu ... select ... left join sys_menu」这种同表自连接守卫：
--    InnoDB 对"目标表同时也是来源表"的 INSERT...SELECT 会加共享锁，若客户端把整个文件放在
--    一个事务里（autocommit=0）执行，很容易报 Lock wait timeout exceeded。
--    改为「先把存在性查进变量，再按变量插入」——语义等价、可重复执行、不会自锁。
-- ============================================================
set @has_resume_menu      = (select count(*) from sys_menu where parent_id = 2000 and path = 'resume');
set @has_application_menu = (select count(*) from sys_menu where parent_id = 2000 and path = 'application');

insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select '简历分析', 2000, 7, 'resume', 'knows/resume/index', 0, 0, 'C', '0', '0', 'knows:resume:list', 'Document', 'admin', sysdate(), '简历智能分析（Markdown体检报告+评分+技能标签）'
where @has_resume_menu = 0;

insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select '投递日志', 2000, 8, 'application', 'knows/application/index', 0, 0, 'C', '0', '0', 'knows:application:list', 'List', 'admin', sysdate(), '秋招投递记录与进度看板'
where @has_application_menu = 0;

-- 定位子菜单 ID（自增分配，用 path 反查，供按钮挂靠）
set @m_resume      = (select menu_id from sys_menu where parent_id = 2000 and path = 'resume');
set @m_application = (select menu_id from sys_menu where parent_id = 2000 and path = 'application');
-- 会话复盘菜单（授权 role5 的会话操作按钮需要）
set @m_review      = (select menu_id from sys_menu where parent_id = 2000 and path = 'review');

-- ============================================================
-- ② 按钮权限点（F）
-- 守卫方式同上：先查该父菜单下已有哪些本功能的按钮，已存在则整组跳过（单条语句是原子的，不会出现半组）
-- ============================================================
-- 简历分析
set @has_resume_btns = (select count(*) from sys_menu where parent_id = @m_resume and perms like 'knows:resume:%');
insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select b.menu_name, @m_resume, b.order_num, '', null, 0, 0, 'F', '0', '0', b.perms, '', 'admin', sysdate(), ''
from (
    select '简历查询' menu_name, 1 order_num, 'knows:resume:query' perms union all
    select '简历上传', 2, 'knows:resume:add'    union all
    select '简历修改', 3, 'knows:resume:edit'   union all
    select '简历删除', 4, 'knows:resume:remove' union all
    select '简历分析', 5, 'knows:resume:analyze'
) b
where @has_resume_btns = 0 and @m_resume is not null;

-- 投递日志
set @has_app_btns = (select count(*) from sys_menu where parent_id = @m_application and perms like 'knows:application:%');
insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select b.menu_name, @m_application, b.order_num, '', null, 0, 0, 'F', '0', '0', b.perms, '', 'admin', sysdate(), ''
from (
    select '投递查询' menu_name, 1 order_num, 'knows:application:query' perms union all
    select '投递新增', 2, 'knows:application:add'    union all
    select '投递修改', 3, 'knows:application:edit'   union all
    select '投递删除', 4, 'knows:application:remove' union all
    select '投递导出', 5, 'knows:application:export'
) b
where @has_app_btns = 0 and @m_application is not null;

-- ============================================================
-- ③ 角色授权（role 1 admin 默认全通，无需 role_menu 行）
-- ============================================================
-- 知识库运营管理员(3)：全部 Knows 菜单与按钮
insert ignore into sys_role_menu(role_id, menu_id)
select 3, menu_id from sys_menu
where menu_id = 2000
   or parent_id = 2000
   or parent_id in (select menu_id from sys_menu where parent_id = 2000);

-- 普通求职用户(5)：开始面试 + 会话复盘 + 简历分析 + 投递日志 及各自操作按钮
insert ignore into sys_role_menu(role_id, menu_id)
select 5, menu_id from sys_menu
where menu_id = 2000
   or (parent_id = 2000 and path in ('start', 'review', 'resume', 'application'))
   or (parent_id = @m_review
       and perms in ('knows:session:end', 'knows:word:export', 'knows:chat:send',
                     'knows:chat:history', 'knows:chat:clear', 'knows:asr:recognize'))
   or (parent_id = @m_resume
       and perms in ('knows:resume:query', 'knows:resume:add', 'knows:resume:edit',
                     'knows:resume:remove', 'knows:resume:analyze'))
   or (parent_id = @m_application
       and perms in ('knows:application:query', 'knows:application:add', 'knows:application:edit',
                     'knows:application:remove', 'knows:application:export'));


-- ################ PART 5/5 执行后验证 ################
-- 1) 新表就位（预期 4 行）
--    SELECT table_name, table_comment FROM information_schema.tables
--    WHERE table_schema = DATABASE()
--      AND table_name IN ('knows_resume','knows_resume_analysis','knows_job_application','knows_job_application_event');
--
-- 2) 会话表补列（预期 2 行，IS_NULLABLE 均为 YES）
--    SELECT column_name, column_type, is_nullable FROM information_schema.columns
--    WHERE table_schema = DATABASE() AND table_name = 'knows_interview_session'
--      AND column_name IN ('resume_id','resume_summary');
--
-- 3) 字典（预期 3 个类型；数据行 3 + 6 + 9 = 18 行）
--    SELECT dict_type, count(*) FROM sys_dict_data
--    WHERE dict_type IN ('knows_analysis_status','knows_apply_channel','knows_apply_status')
--    GROUP BY dict_type;
--
-- 4) 菜单（预期：2 个 C + 11 个 F）
--    SELECT menu_id, menu_name, parent_id, path, component, menu_type, perms FROM sys_menu
--    WHERE parent_id = 2000 OR perms LIKE 'knows:resume:%' OR perms LIKE 'knows:application:%'
--    ORDER BY parent_id, order_num;
--
-- 5) role_menu 授权（预期 role3 = 2 菜单 + 11 按钮；role5 = 4 菜单 + 会话6 + 简历5 + 投递5 按钮）
--    SELECT r.role_id, count(*) FROM sys_role_menu r
--    JOIN sys_menu m ON m.menu_id = r.menu_id
--    WHERE m.menu_id = 2000 OR m.parent_id = 2000
--       OR m.parent_id IN (SELECT menu_id FROM sys_menu WHERE parent_id = 2000)
--    GROUP BY r.role_id;
--
-- 6) 登录后验证：/getRouters 应返回「简历分析」「投递日志」两个菜单（role3/role5 账号）
-- ============================================================
