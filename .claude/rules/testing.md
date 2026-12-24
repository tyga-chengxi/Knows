---
paths:
  - "ruoyi-backend/ruoyi-admin/src/test/**"
  - "vue/RuoYi-Vue3/src/**/*.test.*"
  - "vue/RuoYi-Vue3/src/**/*.spec.*"
  - "vue/RuoYi-Vue3/src/test/**"
  - "scripts/**"
---

# Knows 统一测试规范（测试细则唯一真源）

> **当前状态**：规范先行定型；自动化测试底座（后端 `spring-boot-starter-test`、前端 Vitest、隔离库与 CI）按 [迁移计划](../../docs/audits/2026-12-16-AI协作规范与工程底座迁移计划.md) 在**阶段 3 / 5 / 6 分批落地**。底座建立前，当前必跑门禁仍以根 [AGENTS.md](../../AGENTS.md#验证) 为准（后端 `compile` + 前端 `build:prod` + 人工权鉴核验），严禁把未落地能力说成已通过。

本文件为 Knows 全仓测试分层、编写、装配与禁区的唯一真源。授权边界、五问分诊与双锁定沿根 [AGENTS.md](../../AGENTS.md)；实现约定按端回 [后端规则](backend.md) / [前端规则](frontend.md)。

## 一、四层分工与五不准

每条业务规则只在归属层验证一次，禁止跨层重复铺测：

| 归属层 | 验证内容 | 怎么测（阶段 3 / 6 落地后） | 严禁放在本层 |
|---|---|---|---|
| **L1 纯逻辑（零库零网络）** | `IntentRouter` 规则短路与长度放电、`ScoreBlockParser`、`ResumeReportParser`、`TextChunker`、`AudioValidator`、总分正则、Prompt 片段预算截断；前端 SSE 行解析、`model.js` | 后端 JUnit 5（**不启动 Spring 容器**）；前端 Vitest | 数据库连接、Redis、真实大模型/ASR/邮件、页面 DOM 挂载 |
| **L2 隔离库（权限 / 归属 / 状态 / 配额）** | `OwnerAccess` 越权拒绝、会话结束/归档 CAS、归档只读、清空上下文两模式、配额计数与超限、RAG 只召回公开或本人 | SpringBootTest + Testcontainers（MySQL 8 + Redis，无 Docker 时退回独立 `knows_test` 库）+ 外部依赖替身 | 纯算术/正则枚举、直连本机 `knows` 开发库 |
| **L3 接口权限** | 关键接口缺 perms → 403、角色 3/4/5 权限边界（把 [12-权鉴验证清单](../../docs/interview/12-权鉴验证清单.md) 核心条目自动化） | MockMvc，与 L2 共用隔离容器 | 重复测业务分支细节 |
| **L4 前端行为** | 聊天页 SSE 流式控制等复杂 composable 交互与错误恢复 | Vitest | 纯展示组件、样式像素与布局数值 |

**明确不进自动化测试**：检索效果评测（[rag_eval.md](../../docs/rag_eval.md)）、压测、真实大模型输出质量（消耗真实配额，须用户确认后人工按需执行）。

**五不准**：
1. **禁补丁式命名**：严禁新建 `BugXxxTest`、`FixXxxTest`、`IssueNNTest`、`PatchXxxTest` 等按单号命名的碎测试文件；新增用例归入对应被测类或业务能力的测试文件。
2. **禁跨层重测**：已在 L1 覆盖的纯规则，不在 L2/L3 或前端挂载层重复枚举。
3. **禁绕过造数积木私造整行**：L2 隔离库测试统一走 `src/test/java/com/ruoyi/knows/support/factories/`（用户、会话、聊天记录、简历、知识 5 块积木），严禁在测试中手写整行 `INSERT`。
4. **禁读源码字面冒充业务测**：业务与前端测试严禁读取源码文本做字符串匹配（静态守卫自测除外）。
5. **禁擅改既有测试断言凑绿**：白名单外既有测试一律只读；撞红先修代码或停手报告。

## 二、既有测试三档锁定、预算与隔离清单

- **三档白名单（改码前须在回复顶部与活计划声明 `【既有测试变动：无 / 共 N 处】`）**：
  - **A 档（默认兜底，逐条报批）**：凡不严格满足 B/C 条件的既有测试预期或断言改动（含评分、权限、配额、归属、状态流转、Prompt 顺序与解析规则），必须逐条用大白话说明「原规则 → 新规则」交用户批准。
  - **B 档（严格绑定已批界面）**：仅当界面元素变动已获批时允许同步前端交互接线测试，须遵循「三不断」并经独立审查附中文对照表，严禁削弱同用例内非界面业务/状态断言。
  - **C 档（极窄搬迁）**：仅限文件/类搬迁或重命名导致的导入路径调整，输入与断言语义零变化。
- **测试文件预算**：单个测试文件 **≤ 600 行**（与 Knows 后端 ServiceImpl 预算对齐）。
- **隔离清单（quarantine）与 `.only` 永禁**：
  - 永久禁止提交 `.only` 或未登记的跳过用例。
  - 既有失败只准临时挂起并按固定格式写明根因、负责人与到期日：
    - 后端：`@Disabled("QUARANTINE: <根因> | <负责人> | 到期 yyyy-MM-dd")`
    - 前端：仅允许在登记的 skip 注释注明 `QUARANTINE: <根因> | <负责人> | 到期 yyyy-MM-dd`
  - 全仓隔离总数 **≤ 5 处**，到期报红（阶段 5 由 `check-quarantine` 守卫拦截）。

## 三、后端测试红线（JDK17 + SpringBoot3）

1. **永不调用真实外部服务**：`src/test/resources/application-test.yml` 与测试配置类为 DashScope `ChatModel`、一句话 ASR、`KnowsMailSender` 提供替身 Bean；测试与 CI 严禁注入 `DASHSCOPE_API_KEY` 或 `MAIL_*`。
2. **防误连开发库**：L2 测试基类启动前校验 JDBC URL，命中本机开发库 `knows`（非 `knows_test` 或 Testcontainers 随机库）直接抛异常中止。
3. **纯函数先抽出再测**：`AiServiceImpl` 中需 L1 覆盖的纯逻辑（如预算截断、评分/提示拼接片段）先抽为无依赖协作方法或工具类，不靠 mock 一堆 Mapper 强测。
4. **测试数据脱敏**：测试样本一律使用合成文本，严禁使用真实简历、真实姓名、手机号或个人邮箱。

## 四、前端测试红线（Vue3 + Element Plus + Vitest）

- **测试单位**：只测纯逻辑（SSE 行解析、`model.js`）与独立复杂 composable（如 `useChat.js` 流式状态机）；严禁给纯展示 `.vue` 子组件凑单测。
- **防脆化「三不断」**：
  1. **不断样式类名（`className`）**；
  2. **不断非语义 DOM 物理顺序与嵌套层级**；
  3. **不断长句修饰文案**（优先断言语义角色、表单值、核心关键词与可观察状态结果）。
- **零用例不算通过**：运行命令若 0 条用例执行或全部跳过，视为未验证，不得宣称通过。

## 五、四层门禁分工（目标，阶段 5 落地）

| 层 | 触发时机 | 执行内容 | 禁区 |
|---|---|---|---|
| commit | 本地提交 | **零检查** | — |
| pre-push | 本地推送（目标 < 30s） | 静态守卫（密钥、文件预算、文档断链、`AGENTS.md` 字节、quarantine） | 禁 Maven 构建、禁跑测试 |
| push CI | GitHub Actions 推送 | 静态守卫 + `mvn -B -pl ruoyi-admin -am compile` + L1 测试 + `pnpm build:prod` + Vitest | 禁 L2、禁真实 Key、禁连真实库 |
| 夜间 / 手动 CI | GitHub Actions 定时或手工 | L2 + L3 隔离库测试 | 禁真实大模型/邮件/ASR 调用 |
