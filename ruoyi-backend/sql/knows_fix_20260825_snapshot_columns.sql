-- ============================================================
-- Knows 会话表快照列补齐脚本（待人工验证，不实际连库）
-- 目的：修复 createSession 报错 Unknown column 'interviewer_id'
--       给 knows_interview_session 表补 5 个快照列，并将 role_id 改可空
-- 幂等：逐列判断「存在则跳过、缺失才 ALTER」，重复执行安全
-- 用法：在数据库工具中选中本文件整段一次执行
--       注意 set/prepare/execute/deallocate 需在同一会话内连续执行
-- 日期：2026-08-25
-- ============================================================

-- ① role_id 改可空（createSession 落库 roleId=null，NOT NULL 会直接报错）
alter table knows_interview_session modify column role_id bigint(20) null comment '面试官角色ID（阶段3起弃用置NULL）';

-- ② 补 5 快照列（幂等）
set @db = database();

-- career_id：职业ID（快照）
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='career_id')=0,
  'alter table knows_interview_session add column career_id bigint(20) null comment ''职业ID（快照）'' after user_id', 'select ''skip career_id''');
prepare st from @ddl; execute st; deallocate prepare st;

-- career_name：职业名称（快照）
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='career_name')=0,
  'alter table knows_interview_session add column career_name varchar(50) null comment ''职业名称（快照）'' after career_id', 'select ''skip career_name''');
prepare st from @ddl; execute st; deallocate prepare st;

-- difficulty_level：面试难度（快照）
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='difficulty_level')=0,
  'alter table knows_interview_session add column difficulty_level tinyint(1) null comment ''面试难度（快照）'' after career_name', 'select ''skip difficulty_level''');
prepare st from @ddl; execute st; deallocate prepare st;

-- interviewer_id：面试官ID（快照）【当前缺失，本次将补上】
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='interviewer_id')=0,
  'alter table knows_interview_session add column interviewer_id bigint(20) null comment ''面试官ID（快照）'' after difficulty_level', 'select ''skip interviewer_id''');
prepare st from @ddl; execute st; deallocate prepare st;

-- interviewer_name：面试官名称（快照）
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='interviewer_name')=0,
  'alter table knows_interview_session add column interviewer_name varchar(50) null comment ''面试官名称（快照）'' after interviewer_id', 'select ''skip interviewer_name''');
prepare st from @ddl; execute st; deallocate prepare st;

-- ============================================================
-- 执行后验证（可单独执行）：
-- SELECT COLUMN_NAME, IS_NULLABLE FROM information_schema.columns
-- WHERE table_schema = DATABASE()
--   AND table_name = 'knows_interview_session'
--   AND COLUMN_NAME IN ('role_id','career_id','career_name','difficulty_level','interviewer_id','interviewer_name');
-- 预期：6 行全部返回，且除 role_id 外 IS_NULLABLE 均为 YES，role_id 也应变为 YES
-- ============================================================
