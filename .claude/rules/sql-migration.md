---
paths:
  - "ruoyi-backend/sql/**"
---

# SQL 与迁移规则

新增/修改表、字段、索引、菜单、按钮权限、字典、系统参数、角色授权时读取。

## 基本边界

- AI 只产出 SQL 脚本，不实际连库执行；脚本与交付说明统一标注「待人工验证」，由用户执行并反馈结果。
- 脚本放 `ruoyi-backend/sql/`，命名 `knows_<主题>_<yyyyMMdd>.sql`；一个主题一个脚本，不改写已执行过的历史脚本，修正用新增量脚本。
- 新增脚本须同步核对并更新 [README.md](../../README.md)「数据库初始化」与 [docs/DEPLOY.md](../../docs/DEPLOY.md) 执行顺序列表，保持两处一致。

## 幂等要求（硬性）

- 建表：`create table if not exists`。
- 补列 / 补索引：先查 `information_schema` 判断不存在再执行（可用存储过程或条件语句包裹）。
- 菜单、字典、系统参数：按业务键（`perms`、`dict_type + dict_value`、`config_key`）守卫，存在则跳过。
- 角色授权：`insert ignore`。
- 只有全新空库部署脚本（`knows_deploy_*.sql`）允许 `drop table`，并在文件头写明“仅首次空库执行”。

## 表设计约定

- 业务表 `knows_` 前缀，字符集 utf8mb4；包含审计字段（`create_by`、`create_time`、`update_by`、`update_time`）与逻辑删除字段，与 `KnowsBaseEntity` 对齐。
- 归属类业务表必须有 `user_id` 且建索引（铁则 9）。
- 新增表若需行级过滤，说明是走 `DataScopeInterceptor` 还是 Service 手动过滤（当前拦截器只覆盖会话表）。
- 删列、改类型、删表属不可逆动作，须先在聊天确认并给出回滚脚本。

## 权限与菜单

- 新接口的 perms 标识格式 `knows:<模块>:<动作>`，与 Controller 注解一致。
- 角色说明：`role 1` admin · `role 3` 知识库运营管理员 · `role 4` 只读访客 · `role 5` 普通求职用户；新增菜单须写清授予哪些角色，执行后需重新登录生效。
- 配额只在 `knows_api_quota` 按系统角色配置（铁则 1）。

## 交付格式

交付时给出：脚本路径、做了什么（大白话）、执行顺序、执行后的验证查询、回滚方式（如适用），并标「待人工验证」。
