-- ============================================================
-- Knows 数据库体检脚本（只读，不做任何修改）
-- 用途：跑一次就知道「哪个脚本还没执行 / 哪张表哪列还缺 / 哪些数据要人工配」。
-- 用法：整段顺序执行。三段各自独立，**哪一段报 "Table doesn't exist" 就说明对应脚本还没跑**。
--       · 第 1 段 只看 information_schema（永远安全，任何状态下都能跑完）
--       · 第 2 段 查菜单与字典（需要 ① 已执行）
--       · 第 3 段 查数据与授权行数（需要 Knows 业务表已存在）
-- 映射关系：
--   ① knows_deploy_20260825.sql           全库部署（含若依基础表 + Knows 核心表 + 菜单授权）
--   ② knows_202609_vector.sql             向量表
--   ③ knows_fix_20260825_snapshot_columns.sql  会话快照列（只有旧库才需要）
--   ④ knows_resume_application_20260914.sql    简历 + 投递 4 张表、会话简历快照列、3 组字典、2 菜单
--   ⑤ knows_agent_upgrade_20260914.sql         指标 5 列 + 长期记忆/评测 3 表 + 评测集 42 条
--   ⑥ knows_notify_20260914.sql                通知 3 表 + last_remind_at + 周报菜单
-- 日期：2026-09-29
-- ============================================================

set @db = database();
select database() as `当前数据库`, now() as `体检时间`;

-- ============================================================
-- 【第 1 段】表 / 列 / 索引 存在性（纯 information_schema，绝对安全）
-- ============================================================
select 检查项, 期望, 实际, 判定, 该执行的脚本
from (
    select 1 ord, 'sys_user（若依基础表）' 检查项, '存在' 期望,
        if((select count(*) from information_schema.tables where table_schema=@db and table_name='sys_user')>0,'存在','缺失') 实际,
        if((select count(*) from information_schema.tables where table_schema=@db and table_name='sys_user')>0,'✅','❌ 缺失') 判定,
        '① knows_deploy_20260825.sql' 该执行的脚本
    union all select 2, 'knows_career / interviewer / prompt_template', '3 张都在',
        concat((select count(*) from information_schema.tables where table_schema=@db
                and table_name in ('knows_career','knows_interviewer','knows_prompt_template')),' / 3 张'),
        if((select count(*) from information_schema.tables where table_schema=@db
             and table_name in ('knows_career','knows_interviewer','knows_prompt_template'))=3,'✅','❌ 缺表'),
        '① knows_deploy_20260825.sql'
    union all select 3, 'knows_interview_session / chat_record', '2 张都在',
        concat((select count(*) from information_schema.tables where table_schema=@db
                and table_name in ('knows_interview_session','knows_chat_record')),' / 2 张'),
        if((select count(*) from information_schema.tables where table_schema=@db
             and table_name in ('knows_interview_session','knows_chat_record'))=2,'✅','❌ 缺表'),
        '① knows_deploy_20260825.sql'
    union all select 4, 'knows_knowledge / permission_resource / api_quota', '3 张都在',
        concat((select count(*) from information_schema.tables where table_schema=@db
                and table_name in ('knows_knowledge','knows_permission_resource','knows_api_quota')),' / 3 张'),
        if((select count(*) from information_schema.tables where table_schema=@db
             and table_name in ('knows_knowledge','knows_permission_resource','knows_api_quota'))=3,'✅','❌ 缺表'),
        '① knows_deploy_20260825.sql'
    union all select 5, 'knows_knowledge_vector', '存在',
        if((select count(*) from information_schema.tables where table_schema=@db and table_name='knows_knowledge_vector')>0,'存在','缺失'),
        if((select count(*) from information_schema.tables where table_schema=@db and table_name='knows_knowledge_vector')>0,'✅','❌ 缺失'),
        '② knows_202609_vector.sql'
    union all select 6, '会话表 5 个快照列（career/difficulty/interviewer）', '5 列',
        concat((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session'
                and column_name in ('career_id','career_name','difficulty_level','interviewer_id','interviewer_name')),' / 5 列'),
        if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session'
             and column_name in ('career_id','career_name','difficulty_level','interviewer_id','interviewer_name'))=5,'✅','❌ 缺列'),
        '① 或 ③ knows_fix_20260825_snapshot_columns.sql'
    union all select 10, 'knows_resume / resume_analysis', '2 张都在',
        concat((select count(*) from information_schema.tables where table_schema=@db
                and table_name in ('knows_resume','knows_resume_analysis')),' / 2 张'),
        if((select count(*) from information_schema.tables where table_schema=@db
             and table_name in ('knows_resume','knows_resume_analysis'))=2,'✅','❌ 缺表'),
        '④ knows_resume_application_20260914.sql'
    union all select 11, 'knows_job_application / job_application_event', '2 张都在',
        concat((select count(*) from information_schema.tables where table_schema=@db
                and table_name in ('knows_job_application','knows_job_application_event')),' / 2 张'),
        if((select count(*) from information_schema.tables where table_schema=@db
             and table_name in ('knows_job_application','knows_job_application_event'))=2,'✅','❌ 缺表'),
        '④ knows_resume_application_20260914.sql'
    union all select 12, '会话表 resume_id / resume_summary 列', '2 列',
        concat((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session'
                and column_name in ('resume_id','resume_summary')),' / 2 列'),
        if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session'
             and column_name in ('resume_id','resume_summary'))=2,'✅','❌ 缺列'),
        '④ knows_resume_application_20260914.sql'
    union all select 20, 'chat_record 5 个指标列（intent/耗时/命中）', '5 列',
        concat((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_chat_record'
                and column_name in ('intent','intent_ms','retrieve_ms','rerank_ms','retrieval_hit')),' / 5 列'),
        if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_chat_record'
             and column_name in ('intent','intent_ms','retrieve_ms','rerank_ms','retrieval_hit'))=5,'✅','❌ 缺列'),
        '⑤ knows_agent_upgrade_20260914.sql'
    union all select 21, '会话表 memory_snippet 列', '存在',
        if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session'
             and column_name='memory_snippet')>0,'存在','缺失'),
        if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session'
             and column_name='memory_snippet')>0,'✅','❌ 缺失'),
        '⑤ knows_agent_upgrade_20260914.sql'
    union all select 22, 'knows_user_memory / rag_eval_case / rag_eval_report', '3 张都在',
        concat((select count(*) from information_schema.tables where table_schema=@db
                and table_name in ('knows_user_memory','knows_rag_eval_case','knows_rag_eval_report')),' / 3 张'),
        if((select count(*) from information_schema.tables where table_schema=@db
             and table_name in ('knows_user_memory','knows_rag_eval_case','knows_rag_eval_report'))=3,'✅','❌ 缺表'),
        '⑤ knows_agent_upgrade_20260914.sql'
    union all select 30, 'knows_notify_setting / weekly_report / notify_log', '3 张都在',
        concat((select count(*) from information_schema.tables where table_schema=@db
                and table_name in ('knows_notify_setting','knows_weekly_report','knows_notify_log')),' / 3 张'),
        if((select count(*) from information_schema.tables where table_schema=@db
             and table_name in ('knows_notify_setting','knows_weekly_report','knows_notify_log'))=3,'✅','❌ 缺表'),
        '⑥ knows_notify_20260914.sql'
    union all select 31, 'job_application.last_remind_at 列', '存在（依赖 ④）',
        if((select count(*) from information_schema.tables where table_schema=@db and table_name='knows_job_application')=0,
           '前置表缺失（先跑 ④）',
           if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_job_application'
                and column_name='last_remind_at')>0,'存在','缺失')),
        if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_job_application'
             and column_name='last_remind_at')>0,'✅','❌ 缺失'),
        '⑥（须先执行 ④）'
    union all select 32, 'idx_kja_next_date 索引', '存在（依赖 ④）',
        if((select count(*) from information_schema.tables where table_schema=@db and table_name='knows_job_application')=0,
           '前置表缺失（先跑 ④）',
           if((select count(*) from information_schema.statistics where table_schema=@db and table_name='knows_job_application'
                and index_name='idx_kja_next_date')>0,'存在','缺失')),
        if((select count(*) from information_schema.statistics where table_schema=@db and table_name='knows_job_application'
             and index_name='idx_kja_next_date')>0,'✅','❌ 缺失'),
        '⑥（须先执行 ④）'
) t
order by ord;


-- ============================================================
-- 【第 2 段】菜单与字典（需要 ① 已执行；报 "Table doesn't exist" 就先跑 ①）
-- 预期：Knows 子树 9 个 C 菜单（start/review/career/prompt/interviewer/knowledge/resume/application/report）
-- ============================================================
select '菜单与字典' as 分类, 检查项, 期望, 实际, 判定, 该执行的脚本
from (
    select 1 ord, 'Knows 目录 parent_id=2000' 检查项, '存在' 期望,
        if((select count(*) from sys_menu where menu_id=2000)>0,'存在','缺失') 实际,
        if((select count(*) from sys_menu where menu_id=2000)>0,'✅','❌ 缺失') 判定,
        '① knows_deploy_20260825.sql' 该执行的脚本
    union all select 2, 'Knows 子菜单（C）数量', '9 个',
        concat((select count(*) from sys_menu where parent_id=2000 and menu_type='C'),' 个'),
        if((select count(*) from sys_menu where parent_id=2000 and menu_type='C')>=9,'✅','❌ 不齐'),
        '① 建 6 个；④⑤⑥ 各补自己那 1~2 个'
    union all select 3, '④ 的两个菜单 resume / application', '2 个',
        concat((select count(*) from sys_menu where parent_id=2000 and path in ('resume','application')),' 个'),
        if((select count(*) from sys_menu where parent_id=2000 and path in ('resume','application'))=2,'✅','❌ 缺失'),
        '④ knows_resume_application_20260914.sql'
    union all select 4, '⑥ 的周报菜单 report', '1 个',
        concat((select count(*) from sys_menu where parent_id=2000 and path='report'),' 个'),
        if((select count(*) from sys_menu where parent_id=2000 and path='report')=1,'✅','❌ 缺失'),
        '⑥ knows_notify_20260914.sql'
    union all select 5, '按钮权限点数（knows: 开头）', '47 个',
        concat((select count(distinct perms) from sys_menu where perms like 'knows:%'),' 个'),
        if((select count(distinct perms) from sys_menu where perms like 'knows:%')>=47,'✅','⚠️ 不足（④⑤⑥ 各有按钮段）'),
        '① ④ ⑤ ⑥ 各自含按钮段'
    union all select 6, '字典类型（简历/投递 3 组）', '3 组',
        concat((select count(*) from sys_dict_type where dict_type in
                ('knows_analysis_status','knows_apply_channel','knows_apply_status')),' 组'),
        if((select count(*) from sys_dict_type where dict_type in
             ('knows_analysis_status','knows_apply_channel','knows_apply_status'))=3,'✅','❌ 缺失'),
        '④ knows_resume_application_20260914.sql'
    union all select 7, '字典数据（3 组共 18 条）', '18 条',
        concat((select count(*) from sys_dict_data where dict_type in
                ('knows_analysis_status','knows_apply_channel','knows_apply_status')),' 条'),
        if((select count(*) from sys_dict_data where dict_type in
             ('knows_analysis_status','knows_apply_channel','knows_apply_status'))=18,'✅','❌ 不足'),
        '④ knows_resume_application_20260914.sql'
) t
order by ord;


-- ============================================================
-- 【第 3 段】数据行数与授权（需要 Knows 业务表已存在）
-- 预期：角色 3/4/5 存在、评测集 42 条、role3 授权齐全
-- ============================================================
select '数据与授权' as 分类, 检查项, 期望, 实际, 判定, 后续动作
from (
    select 1 ord, '角色 3（知识管理员）/ 4（访客）/ 5（求职用户）' 检查项, '3 个' 期望,
        concat('角色',(select count(*) from sys_role where role_id in (3,4,5)),
               ' 行级范围',(select count(*) from sys_data_scope)) 实际,
        if((select count(*) from sys_role where role_id in (3,4,5))=3,'✅','❌ 缺失') 判定,
        '① knows_deploy_20260825.sql' 后续动作
    union all select 2, '知识库与面试种子（8 职业 / 16 面试官 / 40 模板）', '8 / 16 / 40',
        concat((select count(*) from knows_career),' / ',(select count(*) from knows_interviewer),' / ',(select count(*) from knows_prompt_template)),
        if((select count(*) from knows_career)>=8 and (select count(*) from knows_prompt_template)>=40,'✅','⚠️ 不足'),
        '① 种子段（也可手工补）'
    union all select 3, '检索评测集用例', '42 条',
        concat((select count(*) from knows_rag_eval_case where del_flag='0'),' 条'),
        if((select count(*) from knows_rag_eval_case where del_flag='0')=42,'✅','❌ 数量不符'),
        '⑤ knows_agent_upgrade_20260914.sql'
    union all select 4, 'role3 / role5 对 Knows 子树的授权行', 'role3 齐全、role5 核心',
        concat('role3=',(select count(*) from sys_role_menu rm join sys_menu m on m.menu_id=rm.menu_id
                        where rm.role_id=3 and (m.menu_id=2000 or m.parent_id=2000
                              or m.parent_id in (select menu_id from sys_menu where parent_id=2000))),
               '  role5=',(select count(*) from sys_role_menu rm join sys_menu m on m.menu_id=rm.menu_id
                        where rm.role_id=5 and (m.menu_id=2000 or m.parent_id=2000
                              or m.parent_id in (select menu_id from sys_menu where parent_id=2000)))),
        if((select count(*) from sys_role_menu where role_id=3)>0,'✅','❌ 未授权'),
        '① ④ ⑤ ⑥ 各自含授权段；改完需重新登录'
    union all select 5, '标签授权数据 knows_permission_resource', '需要人工配',
        concat((select count(*) from knows_permission_resource),' 行'),
        if((select count(*) from knows_permission_resource)>0,'✅ 已配',
           '⚠️ 0 行：除 admin 外，带 tags 的知识条目无法增删改上传'),
        '脚本不含种子，需手工 insert（设计问题第 1 条）'
    union all select 6, '简历分析配额 knows_api_quota.api_type=2', '建议配置',
        concat((select count(*) from knows_api_quota where api_type='2'),' 行'),
        if((select count(*) from knows_api_quota where api_type='2')>0,'✅ 已配',
           '⚠️ 0 行：简历分析不限次数（成本不受控）'),
        '脚本不含种子，需手工 insert（设计问题第 4 条）'
    union all select 7, '通知开关/日志/周报 是否有数据', '按使用情况',
        concat('开关',(select count(*) from knows_notify_setting),
               ' 日志',(select count(*) from knows_notify_log),
               ' 周报',(select count(*) from knows_weekly_report)),
        'ℹ️ 参考', '用户在个人中心开启后才会有数据'
) t
order by ord;
