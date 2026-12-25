-- ============================================================
-- Knows 阶段 5 配额护栏增量脚本（待人工验证，不实际连库）
-- 决策依据：阶段 5 决策点 2A
-- 内容：
--   PART 1  仅向 role_id = 5（普通求职用户）补一条 api_type = '2'（简历智能分析）配额：
--           daily_limit = 20、monthly_limit = 300；不改动既有 role5 api_type 0/1 与其他角色配额
--   PART 2  执行后验证查询（只读，核对新行与既有行均符合预期）
--   PART 3  回滚 DELETE 语句（注释态，按需人工单独执行）
-- 前置依赖：已执行 knows_deploy_20260825.sql（knows_api_quota 已含唯一键 uk_quota_role_api(role_id, api_type)）
-- 幂等：使用 insert ignore，重复执行安全，不修改既有行、不产生脏写
-- 注意：配额配置缓存 TTL 60s；执行后最多 60 秒生效，如需立即生效请重启后端进程
-- 日期：2026-12-25
-- ============================================================


-- ################ PART 1/3 角色简历分析配额（幂等） ################
-- 说明：role_id = 5 的 api_type = '2' 简历分析日限 20 / 月限 300（0 表示该维不限）
insert ignore into knows_api_quota(role_id, api_type, daily_limit, monthly_limit,
                                   create_by, create_time, update_by, update_time, del_flag, remark)
values (5, '2', 20, 300, 'admin', sysdate(), '', null, '0', '阶段5简历分析配额种子（日20/月300）');


-- ################ PART 2/3 执行后验证查询（人工执行核对） ################
-- 1) 确认 role_id = 5 的 api_type = '2' 仅存在 1 行（预期日 20 / 月 300 / del_flag = '0'）
--    SELECT quota_id, role_id, api_type, daily_limit, monthly_limit, del_flag, remark
--    FROM knows_api_quota
--    WHERE role_id = 5 AND api_type = '2';
--
-- 2) 确认 role_id = 5 三条配额完整且既有行未被改动（预期 api_type 0/1 仍为 100/3000）
--    SELECT role_id, api_type, daily_limit, monthly_limit, del_flag
--    FROM knows_api_quota
--    WHERE role_id = 5
--    ORDER BY api_type;
--
-- 3) 确认总数（预期 1；重复执行 PART 1 后仍为 1，验证幂等）
--    SELECT COUNT(*) AS role5_resume_quota_count
--    FROM knows_api_quota
--    WHERE role_id = 5 AND api_type = '2';


-- ################ PART 3/3 回滚语句（按需人工单独执行） ################
-- 说明：仅删除本脚本为 role_id = 5 / api_type = '2' 新增的配额行，不影响其他配额与业务数据。
-- DELETE FROM knows_api_quota
-- WHERE role_id = 5 AND api_type = '2';
