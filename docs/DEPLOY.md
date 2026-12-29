# Knows 部署与上线检查清单

> 本文件整合「部署步骤 + 接下来的问题」，供人工按顺序执行。
> 代码与 SQL 均已就位（阶段 1~8 完成）；剩余全部为**人工数据库验证 + 联调**，CLAUDE.md 铁律：SQL 不实际连库执行，由人工验证。

---

## 1. 环境准备

### 1.1 依赖服务

| 服务 | 要求 | 检查点 |
|---|---|---|
| JDK | 17+ | `java -version` |
| MySQL | 8.x | 建库 `knows`，utf8mb4；`localhost:3306` |
| Redis | 6+/7 | `localhost:6379`，database 0 |
| Node/PNPM | 18+ / 8+ | `pnpm -v` |
| Maven | 3.8+（或 IDE 内置） | 本机可用（已验证）：`C:\Users\Dell\.trae-cn\tools\maven\latest\bin\mvn`，配合 `JAVA_HOME=D:\Development\JAVA\JDK\jdk-17`；`mvn -pl ruoyi-admin -am -DskipTests compile` 已 BUILD SUCCESS |
| Docker | 可选（仅 L2/L3 集成测试需要） | `docker info`；`mvn verify` 会通过 Testcontainers 拉起隔离的 MySQL 8 + Redis 7 容器，无 Docker 时只跑 L1 `mvn test` 即可，`*IT.java` 不会在 `test` 阶段触发 |

> **测试分层运行说明**：L1 纯逻辑单测用 `mvn -pl ruoyi-admin -am test '-Dfile.encoding=UTF-8'`（Surefire 只跑 `*Test.java`，不启动容器、不需要 Docker）。
>
> L2/L3 隔离库集成测试用同命令把 `test` 换成 `verify`（Failsafe 才跑 `*IT.java`，需本机 Docker 可用来启动 Testcontainers 的 MySQL 8 + Redis 7，全程不连真实开发库、不调用真实模型）。
>
> 夜间与手动触发由 `.github/workflows/nightly.yml` 执行 `mvn -B -pl ruoyi-admin -am verify -Dfile.encoding=UTF-8`。**待 Docker/Nightly CI 实跑验证。**

### 1.2 密钥环境变量（启动前必设）

| 变量 | 值 | 必设 |
|---|---|---|
| `DASHSCOPE_API_KEY` | 阿里云百炼 DashScope Key | ✅ 未设**启动即报错** |
| `DB_USERNAME` | MySQL 用户 | ✅ **无兜底值**，未设连不上库 |
| `DB_PASSWORD` | MySQL 密码 | ✅ **无兜底值**，未设连不上库 |
| `TOKEN_SECRET` | JWT 密钥 | ✅ **无默认值**，未设启动失败；生产设为随机 32 位以上字符串 |
| `DRUID_CONSOLE_ENABLED` | 是否启用 Druid 监控控制台 | 可选，默认 `false`（关闭） |
| `DRUID_ALLOW` | Druid 控制台允许来源 | 可选，默认 `127.0.0.1` |
| `DRUID_USERNAME` / `DRUID_PASSWORD` | Druid 控制台账号与强口令 | 仅启用控制台时必设；不提供弱默认口令 |
| `LOG_PATH` | 日志根目录 | 可选，默认 `./logs`（相对后端进程工作目录）；部署建议设为绝对路径且进程有写权限。日志含 `sys-info.log`/`sys-error.log`/`sys-user.log`/`knows-ai.log`，按日轮转保留 60 天 |

PowerShell：`$env:DASHSCOPE_API_KEY="sk-xxx"`；Linux：`export DASHSCOPE_API_KEY=sk-xxx`。

> **环境变量在进程启动时做快照。** 用 `setx` 或「系统属性 → 环境变量」设完后，**必须完全退出并重新打开 IDE（或新开终端）**才会生效；
> 已在运行的 IDEA / 终端 / 服务不会主动重读。验证手法：新开一个 cmd 执行 `echo %DB_USERNAME%`，有值即已生效到新进程。
>
> 现象对照：`${DB_USERNAME}` 未被解析时，占位符会以**字面量**传给 MySQL 驱动，
> 报 `1045 Access denied for user '${DB_USERNAME}'@'localhost'`。**该报错不是账号密码错，而是环境变量没读到。**
> 反面现象：即使用户名写成字面量也能通过 1045 判定 —— 若驱动收到的真的是 `root`，报错里就会是 `'root'@'localhost'`。

> `application-dashscope.yml` 已被 `.gitignore` 忽略且未被跟踪，不随仓库分发。
> `application-druid.yml` 保留在仓库中，但只含占位符：数据库账号口令、Druid 控制台开关/白名单/账号口令全部来自环境变量，不再有明文凭据或弱默认口令。
> 另外历史提交 `cd4e1a0` 里含旧明文口令，**生产库请勿复用该口令**；当前处理只清理配置树，不重写 git 历史。

---

## 2. 数据库初始化（按序执行）

> ⚠️ **先确认你要改的是哪个库**（这是最容易白忙一场的地方）。本仓库存在两套环境，`application-druid.yml` 里写的是**本机**：
>
> | 环境 | 数据源 | 谁在用 |
> |---|---|---|
> | 本地开发 | `jdbc:mysql://127.0.0.1:3306/knows`（MySQL 8.0） | IDEA 里直接 Run `RuoYiApplication` 时用的就是它 |
> | 线上部署 | `106.14.176.93`（MariaDB 10.5） | 部署实例 |
>
> 两者的症状会互相"说谎"：把脚本打到线上、而本机跑着后端 → 定时任务每分钟报
> `Table 'knows.knows_notify_setting' doesn't exist`，可你去线上查那张表明明在。
>
> 判断当前后端连的是哪儿，最可靠的三步（不用猜）：
> 1. 看运行参数：`Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Select ProcessId,CommandLine`，找 `com.ruoyi.RuoYiApplication` 那个进程；
> 2. 看它真正加载的配置：`ruoyi-admin/target/classes/application-druid.yml` 的 `url`（**不是** `src/main/resources` 那份——两份可能不一致）；
> 3. 看错误日志落在哪：`logback-spring.xml` 的日志目录取 `logging.file.path`（默认 `./logs`，可由环境变量 `LOG_PATH` 覆盖为绝对路径），在 Windows 下相对路径解析为**后端进程工作目录**下的 `\logs`（IDE 直接运行通常在工作目录即仓库/模块根下），`sys-error.log` 的写入时间能直接对上"什么时候还在报错"。

> 仓库为「全新空库部署脚本 + 增量脚本」组合；旧版分散的 `knows_20260728.sql` / `knows_menu_20260825.sql` 等已合并进下方 ①。

| 序号 | 文件 | 内容 | 注意事项 |
|---|---|---|---|
| ① | `sql/knows_deploy_20260825.sql` | 全新空库部署：RuoYi 基础表 + 系统角色 3/4/5 + Knows 业务表（含 `knows_knowledge_vector`）+ 8 职业/16 面试官/40 模板 + 菜单授权 | 含 `drop table`，**仅首次空库执行**，勿在已有数据库上跑 |
| ② | `sql/knows_202609_vector.sql` | 知识向量表（独立增量，空库已含时可跳过） | 幂等 |
| ③ | `sql/knows_fix_20260825_snapshot_columns.sql` | 会话表补 5 个快照列 + `role_id` 改可空 | 逐列判断存在则跳过，幂等 |
| ④ | `sql/knows_resume_application_20260914.sql` | **简历智能分析 + 秋招投递日志**：4 张新表、会话表补 `resume_id`/`resume_summary`、3 组字典、2 个菜单 + 11 个按钮权限 + role3/5 授权 | 幂等；`set/prepare/execute` 需在同一会话内连续执行；执行后需**重新登录**才有新菜单 |
| ⑤ | `sql/knows_agent_upgrade_20260914.sql` | **Agent 能力升级**：聊天记录补 5 个指标列（intent/intent_ms/retrieve_ms/rerank_ms/retrieval_hit）、会话表补 `memory_snippet`、`knows_user_memory` 长期记忆表、`knows_rag_eval_case` 评测集（42 条种子）+ `knows_rag_eval_report` 报表、检索评测按钮权限 | 幂等；评测集种子按 `query_text` 守卫，重复执行不增行 |
| ⑥ | `sql/knows_notify_20260914.sql` | **消息通知**：`knows_notify_setting` 开关表、`knows_weekly_report` 周报表、`knows_notify_log` 发送日志表、投递表补 `last_remind_at` + `next_date` 索引、我的周报菜单 + 通知权限点 + role3/5 授权 | 幂等 |
| ⑦ | `sql/knows_rbac_visitor_20261225.sql` | **只读访客（role 4）最小只读授权**：向 `role_id=4` 授予 Knows 目录(2000) + `knows:knowledge:list`/`query` + `knows:session:list`（共 4 条 `sys_role_menu`，严格不含写操作与 AI 计费入口） | 幂等（`insert ignore`），**待人工验证**；执行后 role 4 需重新登录生效 |
| ⑧ | `sql/knows_stage5_quota_guard_20261225.sql` | **阶段 5 配额护栏**：仅向 `role_id=5` 补 `api_type=2`（简历智能分析）配额，`daily_limit=20`、`monthly_limit=300`；不改动既有 api_type 0/1 与其他角色配额 | 幂等（`insert ignore`），前置 ①；**待人工验证**；配额配置缓存 60 秒，需立即生效请重启后端 |
| ⑨ | `sql/knows_m1_task_queue_20261226.sql` | **M1 任务队列与 ShedLock**：新建 `knows_task`、`knows_task_outbox`、`knows_task_attempt`、`shedlock` 四表，并暂停 `sys_job` 中 Knows 重复调度行（保留系统默认 job_id 1/2/3） | 幂等（`create table if not exists`），前置 ①；**待人工验证** |
| ⑩ | `sql/knows_m1_object_storage_20261226.sql` | **M1 对象存储元数据**：`knows_resume` 补 `storage_provider`（空=旧本地目录双读）；`knows_knowledge` 补 `source_object_key` 等 5 列与索引 | 幂等（`information_schema` 判存在），前置 ①④；**待人工验证** |
| ⑪ | `sql/knows_m2_ai_gateway_20261226.sql` | **M2 AI Gateway 与成本台账**：新建 `knows_ai_usage_ledger`、`knows_ai_price_rule`（含默认价格种子），新增 `knows:ai:usage:list` 权限点并仅授权 role 1/3 | 幂等（`create table if not exists` + `insert ignore`），前置 ①；执行后 role 1/3 需重新登录；**待人工验证** |
| ⑫ | `sql/knows_m2_turn_sse_20261226.sql` | **M2 回合任务化与可续传 SSE**：新建 `knows_chat_turn`、`knows_turn_event`，`knows_chat_record` 补 `turn_id`/`citations_json` 列与索引 | 幂等（`information_schema` 判存在），前置 ①；**待人工验证** |
| ⑬ | `sql/knows_m2_rag_qdrant_20261226.sql` | **M2 Qdrant 异步 RAG 与评测门禁**：新建 `knows_knowledge_document`/`knows_knowledge_chunk`（含 `ngram` FULLTEXT）/`knows_rag_collection_state`，扩展评测集/报表列、追加越权/无答案/闲聊样本与 `knows:rag:reconcile` 权限（仅 role 1/3），并幂等映射存量 `knows_knowledge` 待异步重建 | 幂等，前置 ①⑤⑩；执行后 role 1/3 需重新登录；**待人工验证** |
| ⑭ | `sql/knows_m3_auth_session_20261226.sql` | **M3 多端统一账号与服务端会话**：新建 `knows_account`、`knows_external_identity`、`knows_auth_session`、`knows_sms_code_log`，并幂等回填存量 `sys_user.phonenumber` | 幂等（`create table if not exists` + `insert ignore`），前置 ①；**待人工验证** |
| ⑮ | `sql/knows_m3_admin_menu_20261226.sql` | **M3 管理后台 AI 成本与用量菜单**：在 Knows 目录(2000)下幂等注册 `knows/usage/index`（`perms='knows:ai:usage:list'`），仅授权 role 1/3 | 幂等，前置 ①⑪；执行后 role 1/3 需重新登录；**待人工验证** |
| ⑯ | `sql/knows_role_menu_fix_20261225.sql` | **角色菜单修复**：幂等补齐只读访客（role 4）知识库只读（`list`/`query`）+ 会话复盘只读（`list`）菜单授权，与 ⑦ 目标一致且 `insert ignore` 去重；附 role 3 标签权限种子（可选注释段，按需人工启用） | 幂等（`insert ignore`），前置 ①⑦；执行后 role 4 需重新登录生效；**待人工验证** |

### 2.0 新增配置项（application.yml）

| 配置 | 默认值 | 说明 |
|---|---|---|
| `knows.resume.storePath` | `${user.home}/knows-resume` | 简历原文件存储根目录。**必须为私有目录**，不可指向 `ruoyi.profile`（该路径被 `/profile/**` 公共静态映射，链接泄露即等于个人信息泄露）。仅通过带鉴权的 `GET /knows/resume/download/{resumeId}` 下载；部署时确保目录存在且进程有写权限 |
| `knows.intent.llm-enabled` | `true` | 意图路由的模型分类开关。关闭后退化为「规则命中 + 长度放电 + 兜底作答」，不再调用分类模型（本地无网/降本时可关） |
| `knows.rag.candidate-limit` | `200` | 单次检索参与打分的候选行硬上限（1~200）。M2 已禁止 `<=0` 全表扫描（接口与引擎均拒绝） |
| `knows.rag.qdrant.enabled` / `url` / `alias` | `false` / `http://127.0.0.1:6333` / `knows_chunks_active` | M2 Qdrant HTTP 向量存储开关与别名（本地无 Docker 默认关闭走 `NoopVectorStore`；Compose 置 `KNOWS_RAG_QDRANT_ENABLED=true`） |
| `knows.rag.dense-min-cosine` / `rrf-k` / `async-ingest-enabled` | `0.35` / `60` / `true` | 真余弦相似度门槛（`[-1,1]`）、RRF 融合常数与知识异步解析向量化开关 |
| `knows.chat.legacy-send-enabled` | `true` | M2 兼容过渡开关：保留旧 `POST /knows/chat/send`（底层已切入 `AiGateway` + `HybridRagEngine`），待 M3 前端切至 `/knows/sessions/{id}/turns` 后可关停 |
| `knows.ai.budget.enabled` / `mode` / `daily-micros` / `monthly-micros` | `false` / `enforce` / `50000000` / `1000000000` | 平台级 AI 成本护栏（独立于角色配额 `QuotaRateLimiter`；1 元 = 1,000,000 micros；支持 `warn-only` 灰度观察与 `enforce` 100% 阻断） |
| `knows.auth.legacy-token-enabled` / `cookie-secure` / `cookie-same-site` | `true` / `false`（生产 HTTPS 设 `true`）/ `Lax` | M3 多端会话撤销配置：保留旧 RuoYi JWT 兼容过渡窗口；Web/管理端 Refresh Token 走独立 `HttpOnly` Cookie（`KNOWS_C_REFRESH` / `KNOWS_ADMIN_REFRESH`）并强制 `X-Knows-Csrf` 与同源校验 |
| `knows.auth.sms.provider` / `knows.auth.wechat.provider` | `stub` / `stub` | 本地/测试默认安全开发桩（禁 `prod` 启用）；生产经 `KNOWS_SMS_PROVIDER`/`SMS_*` 与 `KNOWS_WX_MP_PROVIDER`/`WX_MP_*` 环境变量切换真实通道 |
| `knows.rag.rerank-enabled` | `true` | 是否启用 gte-rerank 精排。关闭=只走混合召回粗排；重排失败会自动降级为粗排顺序，不影响主链路 |
| `knows.rag.rerank-model` / `rerank-timeout-ms` | `gte-rerank-v2` / `800` | 重排模型与超时。**若模型名/端点与实际不符，表现是"重排静默降级、评测指标无变化"，需看日志 `[重排] 调用失败` 确认** |
| `knows.notify.weekly-cron` | `0 0 20 ? * SUN` | 周报生成时间（默认周日 20:00）。改 cron 需重启；如需管理员在「系统监控→定时任务」维护，可另注册 `sys_job`（`invoke_target = knowsNotifyTask.sendWeeklyReports`），**不要两套同时启用** |
| `spring.task.scheduling.pool.size` | `2` | **必须 ≥2**：周报生成会逐个用户调大模型（可能几分钟），单线程调度器会把每 60 秒的投递提醒扫描一起堵住 |
| `spring.mail.*` | host=`smtp.qq.com`、port=`587`、username/password 空 | 邮件通道。凭证只从环境变量 `MAIL_USERNAME`/`MAIL_PASSWORD` 读取（**不写兜底值，禁止把授权码提交进仓库**）；未配置时通道视为不可用 |

### 2.0.1 邮件环境变量（可选，不设也能跑）

| 变量 | 说明 |
|---|---|
| `MAIL_HOST` / `MAIL_PORT` | SMTP 地址与端口，默认 `smtp.qq.com:587`（STARTTLS） |
| `MAIL_USERNAME` | 发件邮箱（同时作为发件人地址）。**不设即通道未配置** |
| `MAIL_PASSWORD` | SMTP 授权码（QQ/163 邮箱需在网页端开通 SMTP 并生成授权码，**不是登录密码**） |

未配置时的行为：周报与提醒**照常生成并落库、站内可查看**，只是不发信，发送日志状态记为「通道未配置」。配置好后可重试（重试上限 3 次）。

### 2.0.2 执行顺序与依赖（跑之前先看一眼）

| 脚本 | 前置依赖 | 说明 |
|---|---|---|
| ① `knows_deploy_20260825.sql` | 无 | **含 `drop table`，仅首次空库执行**；已有库（`sys_user` 里有数据）**绝不可重跑** |
| ② `knows_202609_vector.sql` | ① | 只建 `knows_knowledge_vector` |
| ③ `knows_fix_20260825_snapshot_columns.sql` | ① | 旧库补会话快照列；① 已含时可跳过 |
| ④ `knows_resume_application_20260914.sql` | ① | 建简历/投递 4 张表 + 3 组字典 + 2 菜单。**⑤⑥ 都依赖它建的表** |
| ⑤ `knows_agent_upgrade_20260914.sql` | ① | 指标 5 列 + 长期记忆/评测 3 表 + 评测集 42 条 |
| ⑥ `knows_notify_20260914.sql` | **④（必须）** | 通知 3 表 + 给 `knows_job_application` 加 `last_remind_at`。④ 未跑时该段会打印「[跳过]…」提示而不是报错 |
| ⑦ `knows_rbac_visitor_20261225.sql` | ① | 为只读访客（role 4）补齐 4 条最小只读 `sys_role_menu` 授权（**待人工验证**）；不改动 role 1/3/5 既有授权 |
| ⑧ `knows_stage5_quota_guard_20261225.sql` | ① | 为 role 5 补 `api_type=2` 简历分析配额日 20/月 300（**待人工验证**）；`insert ignore` 幂等，不改动既有行；配额缓存 60 秒，需立即生效可重启后端 |
| ⑨ `knows_m1_task_queue_20261226.sql` | ① | 新建 `knows_task`/`knows_task_outbox`/`knows_task_attempt`/`shedlock` 并暂停 `sys_job` Knows 重复行（**待人工验证**） |
| ⑩ `knows_m1_object_storage_20261226.sql` | ①④ | `knows_resume` 补 `storage_provider`、`knows_knowledge` 补原文对象 5 列与索引（**待人工验证**） |
| ⑪ `knows_m2_ai_gateway_20261226.sql` | ① | 新建 `knows_ai_usage_ledger`/`knows_ai_price_rule` 与 `knows:ai:usage:list` 权限（仅 role 1/3，**待人工验证**） |
| ⑫ `knows_m2_turn_sse_20261226.sql` | ① | 新建 `knows_chat_turn`/`knows_turn_event` 及 `knows_chat_record` 补 `turn_id`/`citations_json`（**待人工验证**） |
| ⑬ `knows_m2_rag_qdrant_20261226.sql` | ①⑤⑩ | 新建文档/切片/集合状态三表、扩展评测表与样本、`knows:rag:reconcile` 权限与存量映射（**待人工验证**） |
| ⑭ `knows_m3_auth_session_20261226.sql` | ① | 新建多端统一账号、外部身份绑定、服务端会话与短信审计 4 表并回填存量手机号（**待人工验证**） |
| ⑮ `knows_m3_admin_menu_20261226.sql` | ①⑪ | 注册管理后台「AI 成本与用量」菜单（`knows/usage/index`）并仅授权 role 1/3（**待人工验证**） |
| ⑯ `knows_role_menu_fix_20261225.sql` | ①⑦ | 幂等补齐 role 4 知识库/会话复盘只读菜单授权（与 ⑦ 目标一致），附 role 3 标签种子注释段（**待人工验证**） |

> ⚠️ **最常见的失败**：先跑了 ⑥ 而没跑 ④ → `execute st` 报 `Table 'knows.knows_job_application' doesn't exist`。
> 为什么前两句 `set`/`prepare` 显示成功？因为它们只构造、编译语句，**不碰表**；而且我原来的守卫只检查「列是否存在」——
> 表不存在时列自然也不存在，守卫就会去拼 ALTER，直到 `execute` 才失败（提示具有误导性，已修：现在会先判表存在性并打印跳过原因）。

### 2.0.3 体检脚本（只读，随时可跑）

`sql/knows_diagnose_20260929.sql` —— 分三段输出「哪些表/列/菜单/字典/授权还缺 + 该补哪个脚本」：

1. **第 1 段**纯查 `information_schema`（任何状态下都能跑完）→ 直接回答"缺哪些表、哪些列"；
2. **第 2 段**查菜单与字典（**这一段报 `Table doesn't exist` 就说明 ① 没跑**）；
3. **第 3 段**查数据行数与授权（需要业务表已存在），末尾额外提示两处数据：标签授权（`knows_permission_resource`）与简历分析配额（`api_type=2`，现由 ⑧ 号脚本为 role 5 补齐，其余角色按需人工配置）。

### 2.0.4 服务端版本与客户端字符集（实测踩过的两个坑）

**服务端是 MariaDB，不是 MySQL**（线上实例 `10.5.29-MariaDB`）。脚本本身完全兼容，但排查锁时要换表：

| 想查什么 | MySQL 写法（**MariaDB 上不存在**） | MariaDB 写法 |
|---|---|---|
| 谁在阻塞我 | `select * from sys.innodb_lock_waits` | `select * from information_schema.innodb_lock_waits` |
| 元数据锁 | `performance_schema.metadata_locks` | `information_schema.innodb_locks` |
| 未结束事务 | `information_schema.innodb_trx` | 同左（这张有） |
| 连接与长事务 | — | `information_schema.processlist`（看 `time` 大的 `Sleep`） |

**客户端字符集要显式 `set names`**。实测 `mysql.exe`（8.0.45）命令行加 `--default-character-set=utf8mb4` **可能不生效**（`@@character_set_client` 仍是 `latin1`），此时中文不会报错，而是**静默写坏**，且两种坏法看起来完全不同：

- 会话 `character_set_client=latin1` + 脚本是 UTF-8 文件 → **双重编码**（`我的周报` 存成 12 个字符，hex 以 `C3A6` 开头）；
- 反过来把库里正确的 UTF-8 用 latin1 会话读出来 → 终端显示成 `????`（**这只是显示问题，数据是好的**）。

所以「看起来是 `????`」和「数据真的坏了」必须用 `hex()` 区分。给脚本文件首行加一句即可，比命令行参数可靠：

```sql
set names utf8mb4;
```

验证（`我的周报` 正确值应为 4 字符 / 12 字节，hex `E68891E79A84E591A8E68AA5`）：

```sql
SELECT menu_id, hex(menu_name), char_length(menu_name) clen, length(menu_name) blen
FROM sys_menu WHERE menu_id IN (2001, 2068);   -- 与既有正确行对比 clen/blen 比例
```

### 2.1 每份执行后的验证查询

```sql
-- ① 后：角色与配额就位
SELECT role_id, role_key, role_name FROM sys_role WHERE role_id IN (3,4,5);
SELECT role_id, api_type, daily_limit FROM knows_api_quota;

-- ② 后：菜单与授权
SELECT menu_id, menu_name, perms FROM sys_menu WHERE parent_id=2000 ORDER BY order_num;
SELECT COUNT(*) FROM sys_role_menu WHERE role_id=5;   -- 应含 2000/2001/2002 及会话按钮

-- ③ 后：快照列 + del_flag 就位
SELECT career_id, career_name FROM knows_career;
SELECT interviewer_id, career_id, interviewer_name, del_flag FROM knows_interviewer;
SELECT career_id, difficulty_level, del_flag FROM knows_prompt_template;
SELECT quota_id, role_id, api_type, del_flag FROM knows_api_quota;   -- del_flag 应为 '0'（⑩）
SELECT session_id, role_id, career_id, career_name, difficulty_level,
       interviewer_id, interviewer_name FROM knows_interview_session; -- 老数据已回填

-- ④ 后：种子齐全
SELECT COUNT(*) FROM knows_career;              -- 8
SELECT COUNT(*) FROM knows_interviewer;         -- 16（100~103 + 1100~1111）
SELECT COUNT(*) FROM knows_prompt_template;     -- 40（8 职业 × 5 难度）

-- ④ 后（简历分析 + 投递日志）：4 张新表 + 会话补列 + 字典 + 菜单授权
SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()
  AND table_name IN ('knows_resume','knows_resume_analysis','knows_job_application','knows_job_application_event'); -- 4
SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE()
  AND table_name='knows_interview_session' AND column_name IN ('resume_id','resume_summary');                    -- 2
SELECT dict_type, COUNT(*) FROM sys_dict_data
  WHERE dict_type IN ('knows_analysis_status','knows_apply_channel','knows_apply_status') GROUP BY dict_type;    -- 3/6/9
SELECT menu_id, menu_name, component FROM sys_menu
  WHERE parent_id=2000 AND path IN ('resume','application');                                                    -- 2

-- ⑤ 后（Agent 能力升级）：指标列 + 长期记忆表 + 评测集
SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE()
  AND table_name='knows_chat_record'
  AND column_name IN ('intent','intent_ms','retrieve_ms','rerank_ms','retrieval_hit');                           -- 5
SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE()
  AND table_name='knows_interview_session' AND column_name='memory_snippet';                                    -- 1
SELECT COUNT(*) FROM knows_rag_eval_case WHERE del_flag='0';                                                    -- 42（重复执行仍 42）
SELECT topic, COUNT(*) FROM knows_rag_eval_case WHERE del_flag='0' GROUP BY topic;                              -- 8 个主题

-- ⑥ 后（消息通知）：3 张新表 + 投递表补列
SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE()
  AND table_name IN ('knows_notify_setting','knows_weekly_report','knows_notify_log');                          -- 3
SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE()
  AND table_name='knows_job_application' AND column_name='last_remind_at';                                      -- 1
SELECT index_name FROM information_schema.statistics WHERE table_schema=DATABASE()
  AND table_name='knows_job_application' AND index_name='idx_kja_next_date';                                    -- 1

-- ⑦ 后（只读访客 role 4 授权，待人工验证）：预期精确 4 行（2000 + knowledge:list/query + session:list）
SELECT rm.role_id, m.menu_id, m.menu_name, m.perms FROM sys_role_menu rm
  JOIN sys_menu m ON m.menu_id=rm.menu_id
  WHERE rm.role_id=4 AND (m.menu_id=2000 OR m.parent_id=2000 OR m.parent_id IN (SELECT menu_id FROM sys_menu WHERE parent_id=2000));
```

---

## 3. 启动

### 3.1 本地开发（默认 `all` 角色 + `local` 对象存储）

```bash
# 后端（确保环境变量已设；默认不依赖 Docker / MinIO，单机 Redis 即可）
cd ruoyi-backend && mvn spring-boot:run -pl ruoyi-admin   # 或 IDE 运行 RuoYiApplication

# 前端
cd vue/RuoYi-Vue3 && pnpm install && pnpm dev            # http://localhost:1024，代理 /dev-api → 8080
```

### 3.2 M1 Docker Compose 预发/生产部署（双角色 + Redis 分离 + MinIO + ShedLock）

> 以下流程需在具备 Docker Engine / Compose 的环境由人工实测验收（**待 Docker/人工环境验证**）。

1. **准备环境变量**（`.env` 已被 `.gitignore` 忽略，严禁提交）：
   ```bash
   cp .env.example .env
   # 将 .env 内全部 <__CHANGE_ME__> 替换为强口令与真实 DASHSCOPE_API_KEY / TOKEN_SECRET
   docker compose config -q
   ```
2. **冷启动基础栈与 `api`/`worker` 双角色**（可选追加 `--profile nginx` 启用反代）：
   ```bash
   docker compose up -d --build
   docker compose ps
   ```
   - `api` 激活 `SPRING_PROFILES_ACTIVE=druid,dashscope,api`（`knows.worker.enabled=false`、`knows.worker.scheduled-enabled=false`），只对外提供 HTTP/SSE，不消费队列不跑定时任务；
   - `worker` 激活 `SPRING_PROFILES_ACTIVE=druid,dashscope,worker`，不发布任何宿主端口，独立消费 Redis Streams（`stream:task:resume`、`stream:task:weekly`）并执行 `@Scheduled + ShedLock`。
3. **执行 SQL 迁移**：按 §2 顺序在目标 MySQL 8.4 实例执行 ①~⑮，并用 M1/M2/M3 各增量脚本末尾的只读查询核验表/列/权限/`sys_job` 状态。
4. **M2/M3 可选环境变量、契约校验与双壳路由说明**：
   - Qdrant：`KNOWS_RAG_QDRANT_ENABLED=true`、`QDRANT_URL=http://qdrant:6333`、`QDRANT_API_KEY`（内网可留空，跨网必设强口令）；
   - 备用供应商（OpenAI 兼容协议，未配 Key 自动跳过）：`KNOWS_AI_FALLBACK_ENABLED=true`、`AI_FALLBACK_BASE_URL`、`AI_FALLBACK_API_KEY`、`AI_FALLBACK_MODEL`（默认 `deepseek-chat`）；
   - 平台成本预算护栏（独立于角色配额，建议上线首周先 `warn-only` 灰度）：`knows.ai.budget.enabled=true`、`knows.ai.budget.mode=warn-only|enforce`、`daily-micros` / `monthly-micros`；
   - 多端认证与 Cookie/CSRF：HTTPS 生产必须设 `KNOWS_AUTH_COOKIE_SECURE=true`，Web 刷新 `/knows/auth/refresh` 走 `HttpOnly` Cookie + `X-Knows-Csrf` 同源头，小程序带 `X-Client-Type: mini_program` 走响应体；前端 C 端独立消费级路由位于 `/app/**`（含 `/app/login`、`/app/start`、`/app/chat`、`/app/security`），管理后台沿用 `/index` 与 `/knows/**`；
   - 契约同步与漂移校验：改动 `contracts/errors.yaml`、`contracts/events/turn-events.schema.json` 或 `contracts/generated/openapi.yaml` 后执行 `node scripts/generate-contracts.mjs`，并在提交前运行 `node scripts/generate-contracts.mjs --check`（已集成进 `node scripts/run-guards.mjs` 第 7 项守卫）。
5. **运行态核验命令**：
   ```bash
   # 1) 验证 redis-core 为 noeviction + AOF，redis-cache 为 volatile-lru
   docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" CONFIG GET maxmemory-policy
   docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" CONFIG GET appendonly
   docker compose exec redis-cache redis-cli --no-auth-warning -a "$REDIS_CACHE_PASSWORD" CONFIG GET maxmemory-policy

   # 2) 验证 MinIO 4 个私有桶存在（knows-resume / knows-knowledge-src / knows-export / knows-asr-temp）且无匿名读、ASR 桶有 1 天生命周期
   docker compose exec minio mc ls local 2>/dev/null || curl -i http://127.0.0.1:${MINIO_API_PORT:-9000}/knows-resume/

   # 3) 验证 Qdrant 健康、集合别名与管理端对账/重建入口（执行 ⑬ 后在后台触发 POST /knows/knowledge/reindexVector 与 /reconcile）
   curl -fsS http://127.0.0.1:${QDRANT_HTTP_PORT:-6333}/readyz
   curl -fsS http://127.0.0.1:${QDRANT_HTTP_PORT:-6333}/aliases

   # 4) 验证 ShedLock 多副本互斥（扩容 2 个 worker 副本并检查 shedlock 表）
   docker compose up -d --scale worker=2
   docker compose exec mysql mysql -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE" -e "SELECT name, lock_until, locked_by FROM shedlock;"
   ```
   - 历史简历（`storage_provider=''`）在双读窗口内继续回落读取 `knows.resume.storePath` 旧目录，新上传简历统一落 `knows-resume` 私有桶。
   - 如需启用导出旁路归档，确保 `KNOWS_EXPORT_STORE_OBJECT=true`（Compose 默认开启，本地开发默认关闭）；Word 导出接口仍同步返回 `.docx` 流。

### 3.3 M5 可观测叠层、分层限流、隔离压测与备份恢复（待 Docker/人工验证）

1. **叠加启动可观测栈**（监控端口仅绑定 `127.0.0.1`，先在 `.env` 补齐 `GRAFANA_ADMIN_PASSWORD`、`MYSQL_EXPORTER_PASSWORD` 等占位符）：
   ```bash
   docker compose -f docker-compose.yml -f docker-compose.observability.yml up -d
   ```
   - `api` 与 `worker` 均在内网 `9090` 端口暴露 `/actuator/health` 与 `/actuator/prometheus`（`docker-compose.yml` 不发布 9090 宿主机端口，Nginx 对 `/prod-api/actuator` 返回 404）；
   - 设置 `LOG_FORMAT=json` 后，应用日志切换为脱敏单行 JSON 并由 Promtail 采集至 Loki；Grafana 自动加载 5 块预置看板（`monitoring/grafana/dashboards/*.json`），Prometheus 加载 `monitoring/prometheus/alerts/knows-alerts.yml` 告警规则。
2. **分层限流核验**：
   - Nginx（`docker/nginx/nginx.conf`）按认证/AI/上传/常规 API/SSE 并发 5 区分层限流，超限返回 `429`；
   - 后端 `KnowsRateLimiter` + `@KnowsRateLimit` 在 `redis-core` 执行原子 Lua 窗口限流（认证/验证码 fail-closed，普通业务 fail-open + 指标告警），超限返回 `429 RATE_LIMITED` 与 `Retry-After` 响应头。
3. **隔离压测与备份恢复演练入口**：
   - **k6 隔离压测**：见 `loadtest/k6/README.md`（覆盖 1000 在线 / 300 并发 SSE / 100 并发 AI 回合；仅限隔离环境 + Stub/Mock 上游，严禁消耗真实模型配额）；
   - **全量备份与恢复演练**：`scripts/ops/backup-all.sh`（Linux/macOS）或 `scripts/ops/backup-all.ps1`（Windows）统一备份 MySQL + MinIO + Qdrant；`scripts/ops/restore-drill.sh` 执行隔离目标恢复演练并校验 RTO/RPO；
   - **生产发布、回滚与告警应急 SOP**：详见 `docs/ops/PRODUCTION_RUNBOOK.md`。

---

## 4. 上线前检查清单（接下来的问题）

### 4.1 待人工决策项

| # | 问题 | 现状 | 建议 |
|---|---|---|---|
| D1 | 首页「开始模拟面试 / 题库练习」按钮权限收敛 | 已在阶段 3 按 `v-hasPermi`（`knows:session:create` / `knows:knowledge:list`）显隐，无权角色不再误跳 404 | 已落地，待浏览器实屏回归 |
| D2 | `knows_role` 表数据保留（会话复盘 fallback 用），不再新增 | 保留 4 条已迁移数据 | 维持现状；若确认无历史会话，可后续清空 |
| D3 | RAG 压测升级路径 | 关键词召回 | 仅当 P95>500ms 或命中率<80% 时升级向量检索（`docs/rag_pressure_test.md`） |
| D4 | `TOKEN_SECRET` 生产值 | 已移除弱默认值，只从环境变量读取 | 启动前设置随机 32 位以上字符串（见 §1.2） |

### 4.2 待人工验证项（SQL 执行后）

| # | 验证 | 预期 |
|---|---|---|
| V1 | `knows_interview_session.role_id` 可空 | 创建会话成功且 `role_id` 为 NULL |
| V2 | 新建会话落库 5 快照列 | `career_id/career_name/difficulty_level/interviewer_id/interviewer_name` 有值 |
| V3 | career/interviewer/prompt/quota 增删改查 | 正常（`del_flag` 列已补） |
| V4 | 配额限流 | role5 第 101 次 AI/ASR → 403「已达上限」 |
| V5 | 菜单/权限 | role5 只见「开始面试/会话复盘」；role3 见全部 6 菜单 |
| V6 | 旧角色链路清理 | 主页「开始模拟面试」→ `/knows/start`；chat 返回 → `/knows/start`；无 404 |
| V7 | 删除的 `knows:role:*` 无残留引用 | 前后端编译通过（Maven 可用后验证） |
| V8 | 简历智能分析全链路 | 上传 pdf/docx → 分析状态「解析中」→ 20~60s 后转「已生成」并出报告；评分/技能标签就位；失败可「重新生成」；扫描件 PDF 报错「未能提取到文字」；下载原文件正常 |
| V9 | 简历接入面试 | 向导第 3 步可选「关联已分析简历」；开场后 AI 能就简历项目/实习追问（Prompt 已注入简历摘要+预测问题）；未分析的简历不会出现在下拉里 |
| V10 | 投递日志 | 新增记录自动生成时间线首条；改状态自动追加「A → B」事件；可手动补记备注；看板漏斗/渠道/近6月/待跟进数字与列表一致；Excel 导出可打开；越权访问他人记录 ID → 拒绝 |
| V11 | 意图路由 | 对话页依次发「跳过这题」「重新问一遍」「给点提示」「今天好累」「结束面试」与一段长回答：前四条分别出现 `已跳过本题`/`重新提问`/`请求提示`/`闲聊（不计入面试）` 徽标且**该轮不产生评分**，长回答无徽标且正常评分；发「结束面试」后弹窗引导去复盘，会话状态变已结束并异步出总结 |
| V12 | 检索评测 | 知识库页「检索评测」→ 先点「跑基线（不限窗口+关重排）」再点「运行评测」，两次都落报表；「历史报表」页签能看到 `不限(基线)` 与 `200` 两行对比；逐用例明细里未命中行标红，可据此区分"知识库覆盖缺口"与"排序问题" |
| V13 | 通知与邮件 | 个人中心 → 消息通知：未填邮箱时开启被拒并给出提示；填好后开启 → 「发送测试邮件」能收到；「我的周报」页两个页签有数据；未配 `MAIL_USERNAME` 时记录状态为「通道未配置」且内容仍站内可见 |
| V14 | 定时任务不互相阻塞 | 把 `knows.notify.weekly-cron` 临时改成近几分钟，观察周报生成期间 `[投递提醒] 本轮发送` 日志仍按分钟出现（验证调度池 size≥2 生效） |

### 4.3 Tester 回归清单

- **越权**：A 访问 B 的 session（history/send/clear/end/review/export）→ 403；admin 全通
- **串话**：双会话并发交错发消息 → 上下文隔离
- **快照一致性**：建会话后改职业/面试官/难度 → 历史列表/复盘/导出仍显旧快照；压力模式实时取面试官配置
- **兜底**：删模板/停用面试官/删职业后发消息 → DEFAULT_ROLE_PROMPT 不崩
- **端到端**：start → chat → end → review → exportWord 全链路

---

## 5. 故障排查

| 症状 | 原因 | 处理 |
|---|---|---|
| 启动报 `Could not resolve placeholder 'DASHSCOPE_API_KEY'` | 未设环境变量 | 设置后重启 |
| 查询报 `Unknown column 'del_flag'` | ③ 未执行或 ⑩ 遗漏 | 执行 `ALTER TABLE knows_api_quota ADD COLUMN del_flag char(1) default '0'` 等 |
| 创建会话报 `Column 'role_id' cannot be null` | ③ ① 未执行 | 执行 `ALTER TABLE knows_interview_session MODIFY role_id bigint(20) NULL` |
| 登录后无 Knows 菜单 / 主页「开始模拟面试」跳 404 / 面试官管理无页面无跳转 | ② 菜单 SQL 未执行 / 角色未授权。`/knows/*` 无静态路由，全靠登录时 `getRouters()` 从 `sys_menu` 生成 | 执行 `knows_menu_20260825.sql`，检查 `sys_role_menu`；执行后必须**重新登录**（动态路由在登录时生成，不刷新不生效） |
| 面试人设缺失（AI 泛化回复） | ① 未执行（模板表空） | 执行 `knows_deploy_20260825.sql`，`SELECT COUNT(*) FROM knows_prompt_template` |
| 简历分析一直「解析中」不转状态 | DashScope key 无效/欠费，或线程池被拒 | 看后端日志 `简历分析失败 analysisId=...`；抽屉里会显示失败原因并可「重新生成」 |
| 上传简历报「未能从该 PDF 中提取到文字」 | 扫描件/图片型 PDF，无可复制文本 | 改用 DOCX 或可复制文字的 PDF（本功能不含 OCR） |
| 简历下载/删除报「简历原文件不存在」 | `knows.resume.storePath` 迁移后旧文件未随迁 | 迁移时同步拷贝该目录；或对旧简历重新上传 |
| 登录后无「简历分析/投递日志」菜单 | ⑤ 未执行或未重新登录 | 执行 `knows_resume_application_20260914.sql`，检查 `sys_role_menu` 中 role3/5 授权，然后重新登录 |
| 简历分析报 403「今日简历分析次数已达上限」/「本月简历分析次数已达上限，请下月再试」 | `knows_api_quota` 配了 api_type=2 的日限/月限（某维为 0 表示该维不限） | 提高该角色对应维度的上限或置 0（不限）；配额缓存 60 秒，需立即生效可重启后端 |
| 邮件发不出，日志 `error_msg` 为 `535 Authentication failed` | `MAIL_PASSWORD` 填的是邮箱登录密码而非 **SMTP 授权码** | 到邮箱网页端开通 SMTP 并生成授权码；QQ 邮箱还需确认端口 587 + STARTTLS 未被禁用 |
| 邮件发不出，状态一直是「通道未配置」 | `MAIL_USERNAME` 未注入（环境变量没生效） | 检查启动环境变量；注意未配置**不会**导致启动失败，是刻意设计（邮件是旁路能力） |
| 开了提醒但收不到邮件 | ① 没有满足触发条件（无到期且未超停滞阈值）② 今日已发过（每用户每日一封）③ 该投递 2 天内已提醒过 | 看 `knows_notify_log` 的状态与 `biz_key`；确认投递的 `next_date` 已到期或其 `update_time` 早于 `idle_days_threshold` |
| 周报不生成 | ① 用户没开周报 ② 本周无面试与投递（状态 3 无数据跳过）③ 本周已生成过（唯一键） | 查 `knows_weekly_report`；状态 3 属正常行为（不发空邮件） |
| 投递提醒某条重复发 | 不应发生：`(user_id, notify_type, yyyy-MM-dd)` 唯一键占位 + `last_remind_at` 间隔 | 若出现，检查是否手动改过 `knows_notify_log` 或投递的 `last_remind_at` |
| 检索评测指标全为 0 或与预期差异极大 | 评测集用的是**弱标注**（关键词匹配），且可能包含知识库未覆盖的主题 | 看逐用例明细：若某主题整片未命中，先补知识或停用该用例（`status=1`），再重跑 |
| 重排看不到效果（指标与基线一致） | `gte-rerank-v2` 模型名/端点与实际不符 → 静默降级为粗排 | 查日志 `[重排] 调用失败`；确认 DashScope 账号已开通文本重排模型 |
| 执行菜单 SQL 报 `Lock wait timeout exceeded` | ① 老脚本用 `insert into sys_menu ... left join sys_menu` 做幂等守卫（**目标表同时也是来源表**的 INSERT...SELECT 会加共享锁）；② 客户端把整个文件放在一个事务里（`autocommit=0`）执行，锁一直不释放 | 脚本已改为「先查存在性到变量再插入」（④⑤⑥ 均已修）。若仍遇到：`select @@autocommit;` 确认是 1；`rollback;` 清掉本会话残留事务；用下面的语句找到阻塞者后 kill，再单条重跑该 insert（幂等） |
| 定时任务每分钟刷屏 `Table 'knows.knows_notify_setting' doesn't exist`，但你去查那个库表明明在 | **脚本打到了另一个库**：后端跑本机 `127.0.0.1/knows`，而 SQL 执行在线上 `106.14.176.93/knows`（或反之）。`sendFollowUpReminders` 每分钟扫一次 `knows_notify_setting`，所以会稳定复现 | 按 §2 开头的三步确认后端连的是哪个库，把 ②④⑤⑥ 补到**那个**库。确认已修好的判据：`sys-error.log` 的文件修改时间不再前进（用 `stat -c %y` 看），且累计报错条数不再增长 |
| 执行 SQL 报 `Table 'knows.xxx' doesn't exist`（且发生在 `execute st`） | 前置脚本没跑（`prepare` 只编译不校验表，守卫又只判「列是否存在」） | 按 2.0.2 的顺序补跑前置脚本；不确定缺哪些先跑 2.0.3 的体检脚本 |
| 报 `Table 'sys.innodb_lock_waits' doesn't exist` / `performance_schema.metadata_locks` 查不到 | 服务端是 **MariaDB**，这两张是 MySQL 专有 | 按 2.0.4 的表换用 `information_schema.innodb_lock_waits` / `innodb_locks` / `processlist` |
| 菜单名或字典名显示成 `????` | 多数是**读取端**字符集不对（数据本身是好的）；也可能是写入时真的被转成了 `?` | 先用 `hex()` 判断：合法 UTF-8（如 `E68891...`）= 数据没问题，改客户端/终端编码；若 hex 是 `3F3F3F3F` 才是写坏了，删掉重插并 `set names utf8mb4` |
| 中文显示正常但 hex 以 `C3A6` 开头、`char_length` 明显偏大 | **双重编码**：写入会话 `character_set_client=latin1`，脚本 UTF-8 字节被当成 latin1 存了两遍 | 删掉这批行，脚本首行加 `set names utf8mb4;` 重跑（详见 2.0.4） |
| 体检脚本报「未结束事务数 = 1」但反复查都是 1 | 统计语句自己读了真实表 → MariaDB 把这条只读快照也算进 `innodb_trx`（**自观测**） | 单独跑 `select trx_id, trx_state, trx_mysql_thread_id, trx_query from information_schema.innodb_trx;`——返回空就是真的没有未结束事务 |
| `information_schema.statistics` 统计索引数比预期多 | 该表按**索引列**记行，不是按索引记行（`idx_kja_next_date (next_date, del_flag)` 返回 2 行） | 用 `count(distinct index_name)` 或在查询里带上 `index_name` 条件 |
