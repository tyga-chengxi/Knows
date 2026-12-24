---
paths:
  - "ruoyi-backend/**"
---

# 后端开发规则

涉及 `ruoyi-backend/**`（重点 `ruoyi-admin/src/main/java/com/ruoyi/knows/**`）时读取。业务铁则、授权与验证沿根 [AGENTS.md](../../AGENTS.md)；改动前先读对应 `docs/interview/NN-*.md` 模块盘点。

## 工程结构

- 构建：Maven 多模块（`ruoyi-admin` 启动模块，`ruoyi-framework` / `ruoyi-system` / `ruoyi-common` / `ruoyi-quartz` 为若依原生）。启动类 `com.ruoyi.RuoYiApplication`，profiles `druid,dashscope`。
- Knows 业务包 `com.ruoyi.knows`：`controller/`、`service/`（含 `agent/IntentRouter`、`rag/HybridRetriever|DashScopeReranker|KnowledgeVectorIndexer`）、`common/`（配额、归属校验、标签权限、线程池、邮件、定时任务）、`utils/`（文档解析、分片、报告与评分块解析）、`domain/`、`mapper/`。
- 新代码放 `com.ruoyi.knows` 对应子包；不得为 Knows 业务修改若依原生模块，确需改先报批并登记技术债（已有先例：`SysRegisterController`、`SysRegisterService`、`framework/config/knows/*`、`framework/config/SecurityConfig`）。

## 分层约定

- Controller：只做入参校验、`@PreAuthorize("@ss.hasPermi('knows:xxx:yyy')")` 权限注解、调用 Service、组装 `AjaxResult`/`TableDataInfo`；不写业务分支与 SQL。
- Service：业务规则、事务、归属校验；跨模块调用经对方 Service 接口，不直接用对方 Mapper。
- Mapper：MyBatis-Plus `BaseMapper` + `LambdaQueryWrapper`；复杂 SQL 才写 XML。
- 实体继承 `KnowsBaseEntity`，审计字段由 `KnowsMetaObjectHandler` 自动填充，不手动 set。逻辑删除用 `@TableLogic`。
- 文件预算：Controller < 300 行；ServiceImpl < 600 行。存量超限（见 [技术债登记](../../docs/status/风险与技术债登记.md)）只能持平或变小，新增能力优先拆到独立协作类。

## 权限与归属（铁则 5、9 的落地要求）

- 每个新接口必须有 perms 注解，并在 SQL 脚本中补菜单/按钮与角色授权（见 [SQL 规则](sql-migration.md)）。
- `DataScopeInterceptor` 只覆盖会话表；**新业务表必须在 Service 层显式按 `user_id` 过滤**，并用 `OwnerAccess` 做单条归属校验。
- 需要计配额的入口调用 `QuotaRateLimiter`，API 类型取值与 `knows_api_quota` 一致；不得新增按用户的额度配置。
- 知识库标签资源权限走 `KnowsTagPermissionChecker`（位掩码），不在 Controller 里手写判断。

## 异步与定时

- 异步任务统一用 `aiSseExecutor`（`KnowsAsyncExecutorConfig`）；入参只传 ID，任务内重新查库；**不得在异步线程调用 `SecurityUtils` / `validateActive`**，归属与状态校验在提交线程池之前同步完成。
- 定时任务用 `@Scheduled`，Quartz 未启用，不得同时在 `sys_job` 和 `@Scheduled` 配置同一任务；调度线程池容量变化须评估提醒扫描是否被周报阻塞。
- 状态切换（结束会话、归档、周报一周一次）沿用现有 CAS / 唯一键抢占写法，不改成“先查后改”。

## 外部服务与日志脱敏

- DashScope、邮件凭证只从环境变量读取；日志不得打印 Key、口令、完整 Prompt、完整简历/JD 正文、用户完整回答、手机号或完整邮箱（调试需要时只打长度与截断摘要）。
- 调模型的错误需把可读原因透传前端（如欠费、模型未开通），但不得透传内部堆栈。
- ASR 临时文件在 `finally` 中删除；`AsrTempFileCleanTask` 只是兜底，不能替代即时删除。
- **日志底座目标口径（阶段 4 落地，当前尚未实装）**：接入 `TraceIdFilter`（SLF4J MDC + 响应头 `X-Trace-Id`）、`aiSseExecutor` MDC `TaskDecorator`、`@Scheduled` 任务短号、统一带日期/追踪号格式与环境变量路径 `${LOG_PATH:-./logs}`、自动脱敏转换器及 `knows-ai` 专用调用日志；审计保持若依 `@Log` → `sys_oper_log`（涉敏接口用 `excludeParamNames` 排除口令/正文）。

## 契约传播

- 改请求/响应字段、SSE 事件、错误文案或权限标识时，同批修改前端 `api/knows/*.js` 与消费页面，并同步对应 `docs/interview/` 盘点。
- 响应结构沿若依 `AjaxResult`（`code` / `msg` / `data`），不另造信封。

## 验证

- 当前每次改动必跑 `cd ruoyi-backend; mvn -q -pl ruoyi-admin -am -DskipTests compile`。
- 测试分层、五不准、三档既有测试锁定、替身与防误连开发库细则统一见 [统一测试规范](testing.md)（阶段 3/6 落地后生效）；涉及权限/归属的改动按 [12-权鉴验证清单](../../docs/interview/12-权鉴验证清单.md) 给出人工实测步骤。
