# Knows 秋招AI面试助手

基于 **SpringBoot3 + MyBatis-Plus + SpringAI(DashScope) + RuoYi-Vue3 + Element Plus** 的秋招 AI 模拟面试平台。
三步向导选职业/难度/面试官（可选关联简历）→ AI 流式问答 + 压力追问 → 会话复盘 + 整场 Word 导出。语音 / 文字后端无区别。
另含**简历智能分析**（Markdown 体检报告 + 评分 + 技能标签，分析结果可注入面试提问）、**秋招投递日志**（进度时间线 + 统计看板 + Excel 导出）、
**分层记忆与意图路由**（跨会话沉淀薄弱点、按意图分支处理跳过/重问/提示/闲聊）、**周报复盘与投递提醒**（可自助开启，邮件 + 站内双通道）。

> 📄 **代码阅读路线图（从若依原生权鉴出发，6 阶段 + 设计问题清单）**：见 [docs/代码阅读路线图.md](docs/代码阅读路线图.md)
> 📄 **各模块盘点（**自解释：关键方法体/数据结构/SQL 都内联，不看代码也能理解思路**）**：见 [docs/interview/](docs/interview/)
> 00 若依原生权鉴全链路 · 01 意图路由 · 02 流式输出与连接治理 · 03 检索链路与重排 · 04 邮件与定时任务 · 05 长期记忆
> 06 长任务调度与并发治理 · 07 权限配额与隐私 · 08 简历分析与投递日志 · 09 会话生命周期与对话链路 · 10 知识库全链路 · 11 可观测指标与评测口径 · 12 权鉴验证清单（可执行实测）
> 📄 **检索评测方法与基线对照**：见 [docs/rag_eval.md](docs/rag_eval.md)

> 📄 **部署与上线检查清单**（完整步骤 + 待决策/待验证问题）：见 [docs/DEPLOY.md](docs/DEPLOY.md)

---

## 技术栈

| 层 | 技术 |
|---|---|
| 后端 | JDK17 · SpringBoot3 · MyBatis-Plus · SpringAI DashScope(qwen-max) · Redisson |
| 前端 | Vue3 · Vite · Element Plus（RuoYi-Vue3 集成）· Pinia · PNPM · recorder-core（录音） |
| 存储 | MySQL8 · Redis |
| 语音 | 阿里云一句话 ASR（`paraformer-realtime-v2`，强制 16k 单声道 16bit WAV） |

---

## 环境准备

| 依赖 | 版本 | 说明 |
|---|---|---|
| JDK | 17+ | 后端运行 |
| MySQL | 8.x | 数据库 `knows`（utf8mb4） |
| Redis | 6+/7 | 缓存 + 配额限流计数 |
| Node | 18+ | 前端构建 |
| PNPM | 8+ | 前端包管理（`npm i -g pnpm`） |
| Maven | 3.8+ | 后端构建（可选，IDE 内置亦可） |

---

## 密钥环境变量（必设，禁止硬编码）

| 变量 | 说明 | 必设 |
|---|---|---|
| `DASHSCOPE_API_KEY` | 阿里云百炼 DashScope API Key | ✅（未设启动报错） |
| `DB_USERNAME` | MySQL 用户名（**无默认值**） | ✅（未设连不上库） |
| `DB_PASSWORD` | MySQL 密码（**无默认值**） | ✅（未设连不上库） |
| `TOKEN_SECRET` | 若依 JWT 令牌密钥（**无默认值**） | ✅（未设启动报错；生产用随机长字符串） |

**Windows（PowerShell）示例**：
```powershell
$env:DASHSCOPE_API_KEY = "sk-xxxx"
$env:DB_USERNAME      = "root"
$env:DB_PASSWORD      = "<本地 MySQL 口令>"
$env:TOKEN_SECRET     = "<随机32位字符串>"
```
**Linux 示例**（写入 `/etc/profile` 或启动脚本）：
```bash
export DASHSCOPE_API_KEY=sk-xxxx
export DB_USERNAME=root
export DB_PASSWORD=<本地 MySQL 口令>
export TOKEN_SECRET=<随机32位字符串>
```

> 环境变量在**进程启动时快照**：设完变量后必须完全退出并重新打开 IDE / 新开终端才生效。
> 若 `${DB_USERNAME}` 未被解析，会报 `Access denied for user '${DB_USERNAME}'@'localhost'` —— 这是环境变量没读到，不是口令错。

> `application-dashscope.yml` 已加入 `.gitignore` 且未被跟踪，不随仓库分发。
> `.claude/settings.local.json`、`.idea/`、`application-dashscope.yml` 等本地敏感配置与 IDE 产物均已由 `.gitignore` 忽略；`application-druid.yml` 保留在仓库中但只含环境变量占位符，不含明文凭据。

---

## 数据库初始化（按序执行，均为「待人工验证」）

1. **`ruoyi-backend/sql/knows_deploy_20260825.sql`** — 全新空库部署：RuoYi 基础表 + 系统角色(3/4/5) + Knows 业务表 + 配额/权限/行级范围 seed + 8 职业/16 面试官/40 模板 + 菜单授权（含 `drop table`，仅首次空库执行）
2. **`ruoyi-backend/sql/knows_202609_vector.sql`** — 知识向量表（独立增量）
3. **`ruoyi-backend/sql/knows_fix_20260825_snapshot_columns.sql`** — 会话表快照列补齐 + `role_id` 可空
4. **`ruoyi-backend/sql/knows_resume_application_20260914.sql`** — 简历智能分析 + 秋招投递日志：4 张新表、会话表补 `resume_id`/`resume_summary`、3 组字典、2 菜单 + 11 按钮权限 + role3/5 授权
5. **`ruoyi-backend/sql/knows_agent_upgrade_20260914.sql`** — Agent 能力升级：指标列、长期记忆表、RAG 评测集/报表及评测按钮权限
6. **`ruoyi-backend/sql/knows_notify_20260914.sql`** — 消息通知与周报：通知开关/周报/发送日志表、「我的周报」菜单与通知权限点 + role3/5 授权（依赖 4）
7. **`ruoyi-backend/sql/knows_rbac_visitor_20261225.sql`** — 只读访客（role 4）最小只读授权增量：仅授予 Knows 目录(2000) + 知识库只读(`list`/`query`) + 会话复盘只读(`list`)，不授予写操作与计费入口（幂等，**待人工验证**）
8. **`ruoyi-backend/sql/knows_stage5_quota_guard_20261225.sql`** — 阶段 5 配额护栏增量：仅向 role 5（普通求职用户）补简历智能分析(`api_type=2`)配额日 20/月 300，不改动既有角色与 api_type 0/1 配额行（`insert ignore` 幂等，前置 1 号脚本；配额缓存 60 秒，**待人工验证**）
9. **`ruoyi-backend/sql/knows_m1_task_queue_20261226.sql`** — M1 任务队列与 ShedLock 增量：新建 `knows_task`、`knows_task_outbox`、`knows_task_attempt`、`shedlock` 四张表，并幂等暂停 `sys_job` 中 Knows 相关重复调度行（保留系统默认 job_id 1/2/3，**待人工验证**）
10. **`ruoyi-backend/sql/knows_m1_object_storage_20261226.sql`** — M1 对象存储元数据增量：`knows_resume` 补 `storage_provider` 列（空值兼容旧本地目录双读）、`knows_knowledge` 补原文对象引用 5 列与索引（`information_schema` 判存在幂等，**待人工验证**）
11. **`ruoyi-backend/sql/knows_m2_ai_gateway_20261226.sql`** — M2 AI Gateway 与成本台账增量：新建 `knows_ai_usage_ledger`（每次物理尝试 Token 与 micros 成本台账）与 `knows_ai_price_rule`（版本化价格表与种子），新增 `knows:ai:usage:list` 权限点并仅授权 role 1/3（幂等，**待人工验证**）
12. **`ruoyi-backend/sql/knows_m2_turn_sse_20261226.sql`** — M2 回合任务化与可续传 SSE 增量：新建 `knows_chat_turn`（幂等键 + 同会话活跃锁列）与 `knows_turn_event`（事件检查点/终态持久化），`knows_chat_record` 补 `turn_id`/`citations_json` 列与索引（幂等，**待人工验证**）
13. **`ruoyi-backend/sql/knows_m2_rag_qdrant_20261226.sql`** — M2 Qdrant 异步 RAG 引擎与离线评测门禁增量：新建 `knows_knowledge_document`、`knows_knowledge_chunk`（含 `ngram` FULLTEXT 索引）与 `knows_rag_collection_state`，扩展 `knows_rag_eval_case`/`knows_rag_eval_report` 支持四类用例与全量指标，新增 `knows:rag:reconcile` 权限点（仅 role 1/3）并将存量 `knows_knowledge` 幂等映射待重建（幂等，**待人工验证**）
14. **`ruoyi-backend/sql/knows_m3_auth_session_20261226.sql`** — M3 多端统一账号与服务端会话撤销增量：新建 `knows_account`、`knows_external_identity`、`knows_auth_session`、`knows_sms_code_log` 四表，并按 `insert ignore` 幂等回填存量 `sys_user.phonenumber`（幂等，**待人工验证**）
15. **`ruoyi-backend/sql/knows_m3_admin_menu_20261226.sql`** — M3 管理后台 AI 成本与用量菜单增量：在 Knows 目录(2000)下幂等注册菜单「AI 成本与用量」（`component='knows/usage/index'`、`perms='knows:ai:usage:list'`），仅授权 role 1/3（严格排除 role 4/5，执行后需重新登录，**待人工验证**）
16. **`ruoyi-backend/sql/knows_role_menu_fix_20261225.sql`** — 角色菜单修复增量：幂等补齐只读访客（role 4）知识库只读 + 会话复盘只读菜单授权（与 7 号脚本目标一致、`insert ignore` 去重），附 role 3 标签权限种子（可选注释段，按需人工启用，**待人工验证**）

> 增量脚本均幂等（建表 `if not exists`、补列判存在、字典/菜单按业务键守卫、授权与配额 `insert ignore`）。执行后需**重新登录**才会有新菜单；配额配置缓存 60 秒，需立即生效可重启后端。
> 角色说明：`role 1` admin（全通）· `role 3` 知识库运营管理员（全部菜单）· `role 4` 只读访客（知识库浏览 + 会话复盘只读，由 7/16 号脚本授权）· `role 5` 普通求职用户（开始面试 + 会话复盘 + 简历分析 + 投递日志 + 我的周报，受配额限制：ASR/AI 对话日 100/月 3000，简历分析日 20/月 300，由 8 号脚本补齐）。

---

## 启动

### 后端（端口 8080）

```bash
cd ruoyi-backend
# 确保已设置环境变量（见上）
mvn spring-boot:run -pl ruoyi-admin
# 或 IDE 直接运行 com.ruoyi.RuoYiApplication（profiles: druid,dashscope）
```

### 前端（端口 80/开发 1024）

```bash
cd vue/RuoYi-Vue3
pnpm install
pnpm dev        # 开发：http://localhost:1024 代理 /dev-api → 8080
pnpm build      # 生产构建，产物 dist/
```

前端代理配置见 `.env.development`（`VITE_APP_BASE_API=/dev-api`），生产见 `.env.production`。

---

## 核心业务链路

```
三步向导(start) → createSession(职业×难度×面试官×可选简历, 快照落库)
  → chat(SSE流式: 角色Prompt→简历摘要→RAG召回→历史10轮→本次输入)
  → endSession(异步生成综合评价+总分) → review(复盘/继续面试) → exportWord(整场完整对话)

简历分析: 上传(pdf/docx/txt/md) → 解析全文+私有落盘 → 异步qwen-max体检(2s轮询)
  → Markdown报告 + 综合评分 + 技能标签 → 可换JD重新分析 / 失败重试 / 下载原件

投递日志: 新增记录(自动建时间线首条) → 状态流转自动追事件 + 手动补记备注
  → 统计看板(漏斗/渠道/近6月/待跟进) + Excel导出

意图路由: 用户输入 → 规则短路(跳过/换题/提示/结束, 0次模型调用) → 长度放电(长文本必为作答)
  → 模型分类(仅短且含糊的输入) → 分支执行: 作答评分 / 跳过不评分 / 重述同题不推进轮次
  / 只给思路 / 闲聊不入上下文 / 结束面试(零生成直接结束会话)

分层记忆: 短期=最近N轮对话(4000字预算截断) + 长期=knows_user_memory(薄弱点/技能画像)
  长期来源三处(复盘/简历分析/周报, 复用各自已有的大模型调用, 不额外花钱)
  → 创建会话时快照进 memory_snippet → 每轮注入 Prompt(独立500字预算)

周报与提醒: 用户自助开启(默认全关) → 周日20:00汇总本周面试+投递 → LLM复盘 + 薄弱点沉淀
  → 唯一键(user,weekKey)抢占保证一周一次 → 邮件 + 站内双通道(含邮件状态)
  投递提醒: 每分钟扫描, next_date到期或停滞超阈值 → 按用户聚合一封 → 同一投递2天内不重发
```

- **会话隔离**：`sessionId` 唯一维度；AI 异步线程仅从会话快照取数，不依赖 ThreadLocal
- **提示词拼接**：模板(职业×难度) → 变量替换 → 面试官人设 → **简历摘要(选填)** → 本次约束 → 输出格式约束
- **权限链路**：JWT → perms → 标签资源权限(位掩码) → 配额限流 → MyBatis 行级过滤
- **行级归属**：会话/简历/投递日志一律按 `user_id` 过滤（`DataScopeInterceptor` 只覆盖会话表，新表在 Service 手动过滤）
- **RAG 归属过滤**：仅召回「公开 or 本人」知识（不按 career_id 单独过滤，防越权）
- **ASR**：16k 单声道 16bit WAV，识别后临时文件无论成败全部删除
- **异步任务**：简历分析与复盘总结共用 `aiSseExecutor` 线程池（核心8/最大16/队列32），只传 ID 入参、任务内重新查库，不碰 `SecurityUtils`

---

## 目录结构（Knows 相关）

```
ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/
  controller/   会话/聊天/ASR/职业/面试官/提示词/知识库/简历分析/投递日志/检索评测/消息通知/我的周报 控制器
  service/      AiService · 会话/聊天/Word导出/简历分析/投递日志/检索评测/通知/周报/长期记忆 服务
  service/agent/IntentRouter（三层意图路由：规则短路 → 模型分类 → 兜底）
  service/rag/  HybridRetriever(有界候选窗口 + 混合召回) · DashScopeReranker(gte-rerank 精排) · KnowledgeVectorIndexer
  common/       配额限流 · 归属校验 · 标签权限 · 异步线程池 · 邮件发送与HTML模板 · 通知任务 · 定时清理/归档
  utils/        DocumentParser(pdf/docx/txt/md) · TextChunker · ResumeReportParser · ScoreBlockParser
  domain/       实体（会话/聊天/职业/面试官/模板/知识/配额/简历/简历分析/投递/投递事件/长期记忆/评测/通知/周报…）
vue/RuoYi-Vue3/src/
  views/knows/  start(向导) · chat(对话) · review(复盘) · knowledge(知识库,含检索评测弹窗)
                resume(简历分析) · application(投递日志) · report(我的周报) · career · interviewer · prompt
  views/system/user/profile/notifySetting.vue   个人中心 → 消息通知（开关 + 长期记忆查看）
  api/knows/    session · chat · knowledge · career · interviewer · prompt · asr · resume · application · rag · notify · report
ruoyi-backend/sql/   全新库部署 + 增量脚本（向量/快照列/简历投递/Agent升级/消息通知，均待人工验证）
docs/                 DEPLOY 部署清单 · rag_eval 评测方法 · interview/ 各模块面试盘点
```

---

## 运维与安全要点

- **归档**：会话归档时长后台可配置，默认 7 天；归档会话只读（`KnowsSessionArchiveTask`）
- **ASR 临时文件**：定时清理任务兜底删除（`AsrTempFileCleanTask`）
- **简历原文件**：存 `knows.resume.storePath`（默认 `${user.home}/knows-resume`）**私有目录**，刻意不放 `/profile` 公共静态映射；仅经鉴权的 `GET /knows/resume/download/{resumeId}` 下载，删除简历时同步物理删除文件
- **简历/投递隐私**：两个新模块均为「仅本人可见」，不开放管理员越权读取
- **清空上下文**：支持「全清 / 保留最近 N 轮」，N 后台可配置（`knows.context.keepRounds`）
- **配额**：仅绑定系统角色，`sys_role` 管控权限与配额，`knows_role` 管控面试官人设，二者不混用；API 类型 0=ASR / 1=AI对话 / 2=简历分析（无配额行=不限）
- **邮件通道**：凭证只从 `MAIL_USERNAME`/`MAIL_PASSWORD` 环境变量读，**不写兜底值**；未配置时通道视为不可用但不阻断任务（周报与提醒照常生成、站内可查）
- **通知频率闸门**：默认全关（opt-in）· 每用户每日最多 1 封提醒 · 同一投递 2 天内不重复 · 终态投递不再提醒 · 本周无数据不发周报
- **定时任务**：`@Scheduled`（Quartz 在本项目是未启用的死代码：`ScheduleConfig` 全注释、`sys_job` 仅 3 条暂停的默认任务）；调度池 `size=2` 以避免周报生成把每 60 秒的提醒扫描堵住
- **检索指标**：`knows_chat_record` 落 `intent`/`intent_ms`/`retrieve_ms`/`rerank_ms`/`retrieval_hit`，P95、命中率、分类调用占比均可直接 SQL 统计；token 指标用现成的 `token_usage`
- **密钥**：一律环境变量，禁止提交含密钥的配置文件
- **契约单一真源与漂移守卫**：`contracts/errors.yaml`、`contracts/events/turn-events.schema.json`、`contracts/generated/openapi.yaml` 为唯一真源（含 M5 `429 RATE_LIMITED`，共 24 个错误码），执行 `node scripts/generate-contracts.mjs` 同步产出 Java `KnowsErrorCode` 与 `packages/frontend-contracts/`（Web 通过 `@knows/contracts` 与未来小程序同源消费）；`node scripts/generate-contracts.mjs --check` 已纳入第 7 项静态守卫 `check-contracts-drift`
- **多端统一账号与双壳隔离**：Web C 端采用内存 Access Token + `HttpOnly` Refresh Cookie（`KNOWS_C_REFRESH`，强制 CSRF 头与同源检查）并运行在独立消费级路由 `/app/**`（role 5 登录后默认落 `/app/start`）；管理后台保留 `/index` 与 `/knows/**` 原 RuoYi 布局及独立受众 `knows-admin`；小程序通过 `X-Client-Type: mini_program` 在响应体收发 Refresh Token；过渡期保留旧 RuoYi JWT 兼容窗口（`knows.auth.legacy-token-enabled=true`）
- **可观测与分层限流（M5）**：Actuator 仅在内网 `9090` 端口暴露 `/actuator/health` 与 `/actuator/prometheus`（`@Order(1)` 独立内网安全链零侵入原生 `SecurityConfig`，Nginx 对 `/prod-api/actuator` 强返 404）；`LOG_FORMAT=json|text` 支持一键切换脱敏单行 JSON 日志；Nginx 分层 `limit_req`/`limit_conn` 协同 `redis-core` Lua 分布式限流（认证/验证码 fail-closed，普通业务 fail-open 告警，超限返 `429 RATE_LIMITED` + `Retry-After`）

---

## 压测与验证

- **RAG 检索压测**：见 [docs/rag_pressure_test.md](docs/rag_pressure_test.md)
- **M5 隔离压测套件（k6）**：见 [loadtest/k6/README.md](loadtest/k6/README.md)（1000 在线 / 300 并发 SSE / 100 并发 AI 回合，仅限隔离环境与 Mock/Stub 上游，严禁烧真实模型配额）
- **M5 可观测叠层、备份恢复与生产 Runbook**：监控编排见 [docker-compose.observability.yml](docker-compose.observability.yml)，备份恢复脚本见 [scripts/ops/backup-all.sh](scripts/ops/backup-all.sh) / [scripts/ops/restore-drill.sh](scripts/ops/restore-drill.sh)，完整上线/回滚/应急处置见 [docs/ops/PRODUCTION_RUNBOOK.md](docs/ops/PRODUCTION_RUNBOOK.md)
- 越权/串话/限流回归清单：见各阶段交付总结（Tester 环节执行）
