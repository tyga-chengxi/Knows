# Knows 项目协作

Claude Code、Gemini、Codex、Cursor 等所有 AI 工具共用的唯一入口（根 `CLAUDE.md`、`GEMINI.md` 均指向本文件；本文件 UTF-8 上限 16,384 字节）。开工先读本文件，再按「按任务读取」补读专项规则；不遍历全仓。文档、提交说明与对用户说明一律用简体中文。

## 项目与依据

「Knows」：面向 Java 后端秋招的 AI 模拟面试平台，个人项目。主闭环：三步向导（职业 → 难度 → 面试官，可选关联简历）开面试 → SSE 流式问答与压力追问 → 结束后异步生成评价与总分 → 复盘 + 整场 Word 导出；配套简历分析、投递日志、周报与投递提醒、分层记忆、意图路由。

- **技术栈（以代码为准）**：后端 JDK17 · SpringBoot3 · MyBatis-Plus · SpringAI DashScope（qwen-max）· Redisson；前端 Vue3 · Vite · **Element Plus**（若依 RuoYi-Vue3 集成，不是 Ant Design Vue）· Pinia · recorder-core · PNPM；存储 MySQL8 + Redis；知识向量存 **MySQL 向量表**（`ruoyi-backend/sql/knows_202609_vector.sql`），当前检索走关键词降级路径；定时任务用 `@Scheduled`（Quartz 模块未启用）。
- **依据优先级**：代码现状 > 用户明确要求 > `docs/interview/` 模块盘点 > 历史方案（`.claude/落地方案.md`、`docs/superpowers/`）。代码只代表现状，不自动证明正确；规范与代码冲突时**先在聊天报出冲突再处理**，不默默按某一边改。
- **目录**：后端业务 `ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/`；前端业务 `vue/RuoYi-Vue3/src/views/knows/`、`vue/RuoYi-Vue3/src/api/knows/`；SQL `ruoyi-backend/sql/`；文档职责与维护 SOP 见 [docs/README.md](docs/README.md)。

## 业务铁则（任何设计与编码不得违反）

1. 配额只绑定系统角色（`sys_role`），不支持单人自定义额度；`sys_role` 管权限与配额，`knows_role`/面试官配置管人设，二者不混用。API 类型 0=ASR / 1=AI 对话 / 2=简历分析，无配额行即不限。
2. Word 固定导出整场完整对话，无知识库附件、无热词。
3. 清空上下文支持「全清 / 保留最近 N 轮」；N 由系统参数 `knows.context.keepRounds` 后台配置，默认 5。已结束或已归档会话不可清空。
4. 会话归档时长后台可配置，默认 7 天；归档会话只读。
5. 权限校验顺序固定：JWT → perms 功能权限 → 资源权限（知识库标签位掩码）→ 配额限流 → MyBatis 行级过滤。
6. 会话以 `sessionId` 为唯一隔离维度；AI 请求拼接顺序固定（以 `AiServiceImpl::chatStream` 为准）：角色 Prompt（职业×难度模板 → 变量替换 → 面试官人设 → 简历摘要等会话快照片段 → 输出格式约束）→ RAG 召回（闲聊不检索）→ 时序历史（字符预算截断，闲聊不入上下文）→ 本轮意图约束 → 本次用户输入。异步线程只从会话快照取数，不依赖 ThreadLocal / `SecurityUtils`。
7. 语音与文字后端无区别；ASR 音频强制 16k 单声道 16bit WAV；临时文件识别后无论成败全部删除。
8. RAG 只召回「公开 or 本人」知识，不按 career_id 单独放开。
9. 会话、简历、投递日志、长期记忆一律按 `user_id` 归属；简历与投递仅本人可见，不开放管理员越权读取。
10. 通知默认全关（opt-in）；邮件凭证只从环境变量读，不写兜底值。

## 授权与交付边界

- **密钥与个人资料**：口令、Key、Token 只走环境变量；**任何被 git 跟踪的文件（含 `.claude/settings.json`）、文档、终端报告都不得出现明文口令**。本机私有权限写 `.claude/settings.local.json`（已被 ignore）。真实简历内容不得写入仓库或外部服务。
- **数据库**：AI 只出 SQL 脚本，统一标注「待人工验证」，不实际连库执行写操作；只读查询也优先给出语句由用户执行。
- **不可逆动作**：删表/删列、物理删文件、群发邮件、消耗真实模型配额的批量调用、`git push`、重写历史，一律先在聊天确认。
- **若依原生模块**：为 Knows 业务改 `system/`、`monitor/`、`tool/`、`framework/` 等原生代码须先报批，并在 [技术债登记](docs/status/风险与技术债登记.md) 记录原因。
- **对用户沟通三原则**：① 先用一两句大白话讲清「问题 / 影响 / 要不要改」，不贴代码、不按文件流水账汇报；② 改动讲清「原处理 → 新处理 → 页面上看到什么 → 用户怎么操作」，无界面表现就讲后果；③ 首次出现的概念说明是什么、为什么、谁产生。

## 交付闭环

**代码合入 ≠ 交付完成。** 本次改动涉及以下运行依赖时，须逐项核验齐备；缺任意一项只能报告「代码已完成，交付未完成」，并明列待人工完成动作（操作细节见 [docs/DEPLOY.md](docs/DEPLOY.md)）：

1. **SQL 迁移**：新增/改动增量 SQL 已由用户在目标库执行并反馈通过（从「待人工验证」转为已验证；菜单与权限变更须重新登录生效）。
2. **系统参数与字典**：依赖的系统参数（如 `knows.context.keepRounds`）或字典项已在目标库就位。
3. **环境变量与配置**：`DASHSCOPE_API_KEY`、`DB_USERNAME`、`DB_PASSWORD`、`TOKEN_SECRET` 及可选 `MAIL_*` 已在运行进程生效（环境变量在进程启动时快照，设完须重启进程/IDE）。
4. **运行实例同步**：后端已重新编译重启，前端已重新构建或重启开发服务。

## 按任务读取

按实际调用与影响补读，不只看改动目录。

| 任务 / 影响 | 开始前读取 |
|---|---|
| 改前端 `views/knows/**`、`api/knows/**`、`utils/stream.js`、样式 | [前端规则](.claude/rules/frontend.md) |
| 改后端 `com/ruoyi/knows/**` | [后端规则](.claude/rules/backend.md) + 对应 `docs/interview/NN-*.md` |
| 新增/改表、字段、菜单、字典、权限标识 | [SQL 与迁移规则](.claude/rules/sql-migration.md) + `docs/interview/00`、`07`、`12` |
| 改 Prompt、意图路由、检索/重排、评分解析、记忆、周报生成 | [AI 与检索规则](.claude/rules/ai-prompt-rag.md) + `docs/interview/01`、`03`、`05`、`09`、`10` |
| 新增、修改或排查任何测试（后端 / 前端 / 守卫） | [统一测试规范](.claude/rules/testing.md) |
| 请求/响应字段、SSE 事件、错误码、权限标识变化 | 前端 + 后端规则都读，两端一起改，不只改一侧 |
| 复杂任务、多代理协作、跨会话接续 | [开发分诊技能](.claude/skills/development-workflow/SKILL.md) + [派发规范](.claude/skills/development-workflow/references/dispatch.md) |
| 文档维护、一致性审查、任务收口正文归位 | [文档维护技能](.claude/skills/doc-maintenance/SKILL.md) + [文档维护SOP](docs/README.md#文档维护sop) |
| 创建/进入并行 worktree 或本机环境异常 | [Worktree 环境技能](.claude/skills/worktree-setup/SKILL.md) |
| 部署、环境变量、上线检查 | [docs/DEPLOY.md](docs/DEPLOY.md) |

## 任务执行与审查

- **五问（任一为「是」必须先写活计划）**：① 用户看到的分数、评分口径或统计数会变；② 用户可见/可操作范围会变（菜单、perms、配额、角色 3/4/5、归档只读）；③ 已存数据受影响（会话快照、聊天记录、简历文件、长期记忆、投递事件）；④ 前后端两端都要改；⑤ 有不可逆动作或验收标准变化。全否即简单任务：核现状 → 改 → 自验 → 交付，不补空计划（简单任务同样受双锁定与三对账约束）。计划写法见 [plan-authoring](.claude/skills/plan-authoring/SKILL.md) 与 [五问必读映射](.claude/skills/plan-authoring/references/hit-map.md)，唯一存放处 `docs/audits/`。
- **防膨胀十条硬禁令**：
  1. 禁在被 git 跟踪的文件里写口令、Key、Token。
  2. 禁 AI 直接连库执行写操作。
  3. 禁新增非幂等的增量 SQL。
  4. 禁非界面任务改 `.vue` 的 `<template>` 结构与 `<style>`。
  5. 禁未获批的界面可见元素增删改（按钮、弹窗、横幅、徽标、文案、布局）；新异常状态只复用现有 `ElMessage` 轻提示或原字段报错位。
  6. 禁擅改既有测试断言凑绿；撞红先修代码或停手挂起冲突小块报告。
  7. 禁 `git add -A` / `git add .`；禁提交信息只写无意义字符（如 “1”）。
  8. 禁未报批改若依原生模块。
  9. 禁新文件超出文件预算；存量超限文件只能持平或变小；禁写胖根规则（`AGENTS.md` ≤ 16,384 B）。
  10. 禁建第二份活计划、第二份技术债表或永久过程台账；计划收口即删。
- **界面与测试双锁定 + 事后三对账**：改码前在回复顶部与活计划写明 `【界面元素变动：无 / 共 N 处】`（有变动逐处写位置、原样、改后、出现条件，新增或重排附纯文本排版示意）与 `【既有测试变动：无 / 共 N 处】`（**A 档默认兜底**逐条报批；**B 档**仅随已批界面按「三不断」同步且须独立审查对照表；**C 档**仅限搬迁导入且语义零变化；白名单外既有测试一律只读）。交付按 `git diff` 逐处核对界面、测试、文件预算三项，越界改动先还原。
- **文件预算**：Vue 页面 `index.vue` < 500 行；子组件 / composable / model < 300 行；前端 API 文件 < 250 行；Java Controller < 300 行；Java ServiceImpl < 600 行；测试文件 ≤ 600 行。存量超限文件冻结在当前行数，清单见 [技术债登记](docs/status/风险与技术债登记.md)。
- **派发、审查与收口**：多代理派发用 5 项短卡与交回三对账（[派发规范](.claude/skills/development-workflow/references/dispatch.md)）；角色正文唯一维护于 `.agents/roles/`。收口沿 [plan-closeout](.claude/skills/plan-closeout/SKILL.md) 执行「三不归位」（纯底层重构正文归位写 `无`），长期债入 [技术债登记](docs/status/风险与技术债登记.md)，待验入 [当前支持范围](docs/status/当前支持范围.md)，短期已合入观察尾巴入 [到期观察清单](docs/status/pending-observations.yaml)（≤10 条，办结即删，不阻塞删计划）。

## 验证

改完必须实际运行并以输出为准，未运行的写明「未执行」，不把未测说成通过；测试编写与四层分工细则唯一见 [统一测试规范](.claude/rules/testing.md)。

| 改动范围 | 当前必跑 | 备注 |
|---|---|---|
| 静态守卫（全仓） | `node scripts/run-guards.mjs`；改守卫另跑 `node --test scripts/__tests__/guards.test.mjs` | pre-push 自动跑（<30s），覆盖密钥/预算/文档断链/`AGENTS.md` 字节/quarantine |
| 后端编译 + L1 单测 | `cd ruoyi-backend; mvn -pl ruoyi-admin -am test '-Dfile.encoding=UTF-8'` | 零库零容器纯逻辑单测；PowerShell 5.1 需给 `-D` 参数加单引号；PATH 无 `mvn` 时用本机 `mvn.cmd` + `JAVA_HOME`（JDK 17） |
| 前端单测 + 构建 | `cd vue/RuoYi-Vue3; pnpm check`（含 `pnpm test` + `pnpm build:prod`） | Vitest 纯逻辑单测 + Vite 生产构建门禁 |
| SQL | 只做静态核对（幂等守卫、业务键、授权 `insert ignore`），标「待人工验证」 | 不连库 |
| 界面 | 用户在浏览器自行验收；AI 不得声称已目视确认 | |

- **门禁分层**：commit 零检查 → pre-push 跑 5 项轻量静态守卫（`scripts/git-hooks/install.ps1` 或 `install.sh` 激活，禁构建与测试）→ push CI（`.github/workflows/ci.yml`：静态守卫 + 后端 L1 + 前端 Vitest 与构建）→ 夜间/手动 CI（L2/L3 隔离库，**阶段 6 落地**，禁真实模型调用）。

## Git

- **提交规范**：`<type>(<scope>): <一句话中文>`，type 取 `feat / fix / refactor / perf / docs / test / chore / sql / revert`，模板见 [.gitmessage.txt](.gitmessage.txt)（本机启用：`git config commit.template .gitmessage.txt`）。
- **暂存与清理**：只显式暂存本次改动路径；一提交一件事；整理性提交注明「整理性」；删除文件（尤其 SQL）单独提交并写明原因。
- **分支与版本 tag**：单人日常直接在 `master` 开发；大改动或并行任务用独立分支或 worktree（[worktree-setup](.claude/skills/worktree-setup/SKILL.md)），闭环后再合回。可部署版本打语义化 tag `v<主>.<次>.<修>`。`git push` 需用户确认。

## 注释

只补不明显的业务含义、适用条件、限制与原因；不复述代码、不写进度。改行为时同步核对注释；注释与实现冲突先核需求，不据注释改业务。
