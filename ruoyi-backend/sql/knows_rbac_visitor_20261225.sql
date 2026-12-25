-- ============================================================
-- Knows 只读访客（role_id = 4）RBAC 增量授权脚本（待人工验证，不实际连库）
-- 决策依据：阶段 3 决策 2A
-- 内容：
--   PART 1  仅向 role_id = 4（只读访客 visitor）授予 Knows 最小只读菜单/按钮权限：
--           - menu_id = 2000（Knows 面试目录）
--           - knows:knowledge:list（知识库管理列表）
--           - knows:knowledge:query（知识详情查询）
--           - knows:session:list（会话复盘列表/详情）
--   PART 2  执行后验证查询（只读，核对 role_id = 4 实际生效的 4 条授权）
--   PART 3  回滚 DELETE 语句（注释态，按需人工单独执行）
-- 前置依赖：已执行 knows_deploy_20260825.sql（sys_role 含 role_id=4，sys_menu 含 2000 及对应子菜单/按钮）
-- 幂等：使用 insert ignore into sys_role_menu，重复执行安全，不改动 role 1/3/5 既有授权
-- 注意：执行完成后，使用 role_id = 4 账号需重新登录（或刷新重新拉取 getInfo/getRouters）生效
-- 日期：2026-12-25
-- ============================================================


-- ################ PART 1/3 角色授权（幂等） ################
-- 说明：仅授予 role_id = 4 目录 2000 + 知识库只读(list/query) + 会话复盘只读(list)，
--       严格不授予新增/修改/删除/导出/面试创建/AI对话/ASR语音等任何写操作或计费权限。
insert ignore into sys_role_menu(role_id, menu_id)
select 4, m.menu_id
from sys_menu m
where m.menu_id = 2000
   or (m.parent_id = 2000 and m.perms in ('knows:knowledge:list', 'knows:session:list'))
   or (m.parent_id in (select menu_id from sys_menu where parent_id = 2000)
       and m.perms = 'knows:knowledge:query');


-- ################ PART 2/3 执行后验证查询（人工执行核对） ################
-- 1) 确认 role_id = 4 角色存在（预期 1 行：只读访客 / visitor）
--    SELECT role_id, role_name, role_key, status, del_flag
--    FROM sys_role
--    WHERE role_id = 4;
--
-- 2) 确认 role_id = 4 在 Knows 子树下的授权明细（预期精确 4 行：2000 + knowledge:list + knowledge:query + session:list）
--    SELECT rm.role_id, m.menu_id, m.parent_id, m.menu_name, m.menu_type, m.path, m.component, m.perms
--    FROM sys_role_menu rm
--    JOIN sys_menu m ON m.menu_id = rm.menu_id
--    WHERE rm.role_id = 4
--      AND (m.menu_id = 2000
--           OR m.parent_id = 2000
--           OR m.parent_id IN (SELECT menu_id FROM sys_menu WHERE parent_id = 2000))
--    ORDER BY m.parent_id, m.order_num, m.menu_id;
--
-- 3) 确认总数（预期 4；重复执行 PART 1 后仍为 4，验证幂等）
--    SELECT COUNT(*) AS visitor_knows_menu_count
--    FROM sys_role_menu rm
--    JOIN sys_menu m ON m.menu_id = rm.menu_id
--    WHERE rm.role_id = 4
--      AND (m.menu_id = 2000
--           OR m.parent_id = 2000
--           OR m.parent_id IN (SELECT menu_id FROM sys_menu WHERE parent_id = 2000));


-- ################ PART 3/3 回滚语句（按需人工单独执行） ################
-- 说明：仅撤销本脚本向 role_id = 4 授予的 4 条 sys_role_menu 记录，不影响其他角色与菜单定义。
-- DELETE FROM sys_role_menu
-- WHERE role_id = 4
--   AND menu_id IN (
--       SELECT menu_id
--       FROM sys_menu
--       WHERE menu_id = 2000
--          OR (parent_id = 2000 AND perms IN ('knows:knowledge:list', 'knows:session:list'))
--          OR (parent_id IN (SELECT menu_id FROM sys_menu WHERE parent_id = 2000)
--              AND perms = 'knows:knowledge:query')
--   );
