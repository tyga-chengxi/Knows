-- ============================================================
-- Knows 角色菜单修复增量脚本（待人工验证，不实际连库）
-- 决策依据：阶段 3 路由/菜单/权限守卫治理
-- 内容：
--   PART 1  幂等补齐只读访客（role_id = 4）最小只读授权：
--           - menu_id = 2000（Knows 面试目录）
--           - knows:knowledge:list（知识库管理菜单/列表）
--           - knows:knowledge:query（知识详情查询按钮）
--           - knows:session:list（会话复盘菜单/列表）
--   PART 2  可选段（注释态）：role 3（知识库运营管理员）标签权限种子参考，
--           仅按需人工确认标签后启用，避免默认拒绝导致带标签知识不可维护
--   PART 3  执行后验证查询（只读，人工执行核对）
--   PART 4  回滚 DELETE 语句（注释态，按需人工单独执行）
-- 前置依赖：已执行 knows_deploy_20260825.sql（sys_role 含 role_id=4，sys_menu 含 2000 及对应子菜单/按钮）
-- 幂等：sys_role_menu 使用 insert ignore，重复执行安全；标签种子依赖唯一键 uk_perm_role_tag 去重；
--       不改动 role 1/3/5 既有菜单授权
-- 说明：与 knows_rbac_visitor_20261225.sql 目标一致且均幂等，重复执行不会产生重复授权行；
--       严格不授予 role 4 任何写操作、导出、面试创建、AI 对话或 ASR 等计费入口
-- 注意：执行完成后，使用 role_id = 4 账号需重新登录（或刷新重新拉取 getInfo/getRouters）生效
-- 日期：2026-12-25
-- ============================================================

set names utf8mb4;


-- ################ PART 1/4 role 4 只读菜单授权（幂等） ################
insert ignore into sys_role_menu(role_id, menu_id)
select 4, m.menu_id
from sys_menu m
where m.menu_id = 2000
   or (m.parent_id = 2000 and m.perms in ('knows:knowledge:list', 'knows:session:list'))
   or (m.parent_id in (select menu_id from sys_menu where parent_id = 2000)
       and m.perms = 'knows:knowledge:query');


-- ################ PART 2/4 role 3 标签权限种子（可选，默认注释不执行） ################
-- 说明：标签权限为“默认拒绝”；若 role 3 需维护带标签知识，请先确认实际标签名后取消注释执行。
--       31 = 1(查) + 2(增) + 4(改) + 8(删) + 16(上传) 全部权限位。
--       唯一键 uk_perm_role_tag(role_id, resource_tag) 保证 insert ignore 幂等。
-- insert ignore into knows_permission_resource(role_id, resource_tag, permission, create_by, create_time)
-- values
--   (3, '算法',     31, 'admin', sysdate()),
--   (3, '数据库',   31, 'admin', sysdate()),
--   (3, '项目经验', 31, 'admin', sysdate()),
--   (3, '内部资料', 31, 'admin', sysdate());


-- ################ PART 3/4 执行后验证查询（人工执行核对） ################
-- 1) 确认 role_id = 4 角色存在（预期 1 行：只读访客 / visitor）
--    SELECT role_id, role_name, role_key, status, del_flag
--    FROM sys_role
--    WHERE role_id = 4;
--
-- 2) 确认 role_id = 4 在 Knows 子树下的授权明细（预期 4 行：2000 + knowledge:list + knowledge:query + session:list）
--    SELECT rm.role_id, m.menu_id, m.parent_id, m.menu_name, m.menu_type, m.path, m.component, m.perms
--    FROM sys_role_menu rm
--    JOIN sys_menu m ON m.menu_id = rm.menu_id
--    WHERE rm.role_id = 4
--      AND (m.menu_id = 2000
--           OR m.parent_id = 2000
--           OR m.parent_id IN (SELECT menu_id FROM sys_menu WHERE parent_id = 2000))
--    ORDER BY m.parent_id, m.order_num, m.menu_id;
--
-- 3) 确认不存在写操作/计费入口授权（预期 0 行）
--    SELECT rm.role_id, m.menu_id, m.menu_name, m.perms
--    FROM sys_role_menu rm
--    JOIN sys_menu m ON m.menu_id = rm.menu_id
--    WHERE rm.role_id = 4
--      AND m.perms IS NOT NULL AND m.perms <> ''
--      AND m.perms NOT IN ('knows:knowledge:list', 'knows:knowledge:query', 'knows:session:list');
--
-- 4) 若启用 PART 2，确认 role 3 标签授权（预期 4 行）
--    SELECT role_id, resource_tag, permission
--    FROM knows_permission_resource
--    WHERE role_id = 3
--    ORDER BY resource_tag;


-- ################ PART 4/4 回滚语句（按需人工单独执行） ################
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
--
-- 若启用 PART 2，单独撤销 role 3 标签种子：
-- DELETE FROM knows_permission_resource
-- WHERE role_id = 3
--   AND resource_tag IN ('算法', '数据库', '项目经验', '内部资料');
