---
paths:
  - "ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/service/impl/AiServiceImpl.java"
  - "ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/service/agent/**"
  - "ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/service/rag/**"
  - "ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/utils/**"
  - "docs/rag_eval.md"
  - "docs/rag_pressure_test.md"
---

# AI、Prompt 与检索规则（Knows 专项）

改 Prompt 拼接、意图路由、检索与重排、评分解析、复盘总结、简历分析、长期记忆、周报生成时读取。先读对应盘点：[01-意图路由](../../docs/interview/01-意图路由.md)、[03-检索链路与重排](../../docs/interview/03-检索链路与重排.md)、[05-长期记忆](../../docs/interview/05-长期记忆.md)、[09-会话生命周期与对话链路](../../docs/interview/09-会话生命周期与对话链路.md)、[10-知识库全链路](../../docs/interview/10-知识库全链路.md)、[11-可观测指标与评测口径](../../docs/interview/11-可观测指标与评测口径.md)。

## Prompt 拼接（铁则 6）

- 唯一入口 `AiServiceImpl::chatStream` / `buildRolePrompt` / `buildPrompt`。顺序固定：角色 Prompt（模板 → 变量替换 → 面试官人设 → 会话快照片段如简历摘要 → 输出格式约束）→ RAG 召回 → 时序历史 → 本轮意图约束 → 本次输入。调整顺序属于五问 ①，必须先写计划。
- 各段预算独立，互不挤占：历史 `HISTORY_BUDGET_CHARS`、简历摘要 `RESUME_SUMMARY_MAX_CHARS` 等常量；改预算须说明对 token 与效果的影响。
- RAG 片段与用户输入须带明确边界标记，防止知识库文档或用户输入覆盖系统指令（[优化方案](../../docs/优化方案.md) 已列为前置项）。
- 模板与面试官配置有 5 分钟本地缓存，管理端改动延迟生效属已知行为，不要为此去掉缓存。

## 意图路由

- 三层顺序固定：规则短路（0 次模型调用）→ 长度放电（长文本必为作答）→ 模型分类（仅短且含糊输入）→ 兜底作答。
- 意图集合：ANSWER / SKIP / REASK / HINT / CHITCHAT / END；分支行为（是否评分、是否推进轮次、是否入上下文）以 `AiServiceImpl` 类注释为准。新增意图须前后端同改并更新 [01-意图路由](../../docs/interview/01-意图路由.md)。
- 规则词表变化会直接改变用户可见行为（五问 ②），需报批。

## 检索

- 归属过滤：只召回「公开 or 本人」（铁则 8），不得按 career_id 放开。
- 检索、重排参数（阈值、TopK、候选窗口）调整须附 [rag_eval.md](../../docs/rag_eval.md) 口径的前后对照，不凭感觉改。
- 指标落库字段（`intent`、`intent_ms`、`retrieve_ms`、`rerank_ms`、`retrieval_hit`、`token_usage`）口径以 [11-可观测指标与评测口径](../../docs/interview/11-可观测指标与评测口径.md) 为准，改字段含义须同步该文档。

## 评分与结构化输出

- 当前单题评分依赖正文末尾 `【评分与建议】` 块 + 正则解析（`ScoreBlockParser`），总评依赖 `x.x/10` 正则；任何格式改动须同时改解析器、按 [统一测试规范](testing.md) 补 L1 零库解析测试（阶段 3 落地后生效），并保留解析失败的回退路径。
- 评分块在流式阶段必须过滤，候选人不可见（静默评分是产品设计，不是缺陷）。
- 迁移到 JSON 结构化输出属于五问 ①④，须写计划并保留旧格式回退。

## 成本与安全

- 新增模型调用前先确认是否能复用已有调用（长期记忆即复用复盘/简历分析/周报的调用，不额外花钱）。
- 日志与指标不得记录完整简历正文、手机号、邮箱；调试打印 Prompt 时须脱敏或截断。
- 批量重跑（重建向量、重算评分、重生成周报）会消耗真实配额，属不可逆动作，须先确认。
