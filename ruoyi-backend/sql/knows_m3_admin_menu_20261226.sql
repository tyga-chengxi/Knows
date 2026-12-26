-- ============================================================
-- Knows M3 管理后台 AI 成本与用量菜单增量脚本（待人工验证，不实际连库）
-- 决策依据：M3 执行计划（UI-4，仅向 role 1 / role 3 授权，严格排除 role 4 访客与 role 5 普通用户）
-- 内容：
--   PART 1  在 Knows 目录(2000)下幂等注册菜单「AI 成本与用量」(path='usage', component='knows/usage/index', perms='knows:ai:usage:list')
--   PART 2  仅向 role 1(admin) 与 role 3(知识库运营管理员) 授予该菜单（insert ignore 幂等）
--   PART 3  执行后只读验证查询与注释态回滚说明
-- 前置依赖：已执行 knows_deploy_20260825.sql（sys_menu 含目录 2000，sys_role 含 1/3）
-- 幂等：按 component / perms 业务键守卫，重复执行安全；执行后 role 1/3 需重新登录刷新动态路由。
-- 日期：2026-12-26
-- ============================================================

SET NAMES utf8mb4;


-- ################ PART 1/3 注册「AI 成本与用量」菜单（幂等） ################

set @usage_menu_exists := (
    select count(*) from sys_menu
    where parent_id = 2000 and component = 'knows/usage/index'
);

set @usage_btn_id := (
    select menu_id from sys_menu
    where perms = 'knows:ai:usage:list' and menu_type = 'F'
    order by menu_id asc limit 1
);

-- 若 11 号 M2 SQL 已建同名按钮行，升级为正式菜单页（避免出现两条相同 perms 的重复菜单）；否则新增菜单行
set @sql_upgrade_or_insert := if(
    @usage_menu_exists > 0,
    'select 1',
    if(
        @usage_btn_id is not null,
        concat(
            "update sys_menu set menu_name='AI成本与用量', parent_id=2000, order_num=95, path='usage', ",
            "component='knows/usage/index', menu_type='C', visible='0', status='0', icon='money', ",
            "update_by='migration_m3', update_time=now() where menu_id=", @usage_btn_id
        ),
        concat(
            "insert into sys_menu (menu_name, parent_id, order_num, path, component, is_frame, is_cache, ",
            "menu_type, visible, status, perms, icon, create_by, create_time, remark) ",
            "values ('AI成本与用量', 2000, 95, 'usage', 'knows/usage/index', 1, 0, 'C', '0', '0', ",
            "'knows:ai:usage:list', 'money', 'migration_m3', now(), 'M3 AI成本台账管理菜单')"
        )
    )
);

prepare st_m3_usage_menu from @sql_upgrade_or_insert;
execute st_m3_usage_menu;
deallocate prepare st_m3_usage_menu;


-- ################ PART 2/3 仅授权 role 1(admin) 与 role 3(运营管理员)（幂等） ################

insert ignore into sys_role_menu (role_id, menu_id)
select 1, menu_id from sys_menu
where parent_id = 2000 and component = 'knows/usage/index';

insert ignore into sys_role_menu (role_id, menu_id)
select 3, menu_id from sys_menu
where parent_id = 2000 and component = 'knows/usage/index';


-- ################ PART 3/3 执行后只读验证查询（待人工验证） ################
-- SELECT menu_id, menu_name, parent_id, path, component, menu_type, perms
--   FROM sys_menu WHERE parent_id = 2000 AND component = 'knows/usage/index';
-- SELECT rm.role_id, m.menu_name, m.perms FROM sys_role_menu rm
--   JOIN sys_menu m ON m.menu_id = rm.menu_id
--  WHERE m.component = 'knows/usage/index' ORDER BY rm.role_id;
-- （预期仅返回 role_id=1 与 role_id=3，不含 role 4 / role 5）
--
-- 回滚说明（人工确认后执行）：
-- DELETE FROM sys_role_menu WHERE menu_id IN (SELECT menu_id FROM sys_menu WHERE component = 'knows/usage/index');
-- DELETE FROM sys_menu WHERE component = 'knows/usage/index';
