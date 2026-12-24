# Knows RAG 检索压测方案

> 适用对象：`KnowsKnowledge` 知识库关键词召回（[KeywordRetriever.java](../../ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/service/rag/KeywordRetriever.java)）
> 本文为**方案文档**，由人工按步骤执行，不涉及代码改动。

## 1. 现状与风险

当前实现为「妥协态」关键词召回：

- 检索链路：`selectList(公开 or 本人)` 一次性拉全量 → 内存逐条评分（标题+5/正文+3/标签+3，归属+2/3，职业+1）→ 排序取 Top3
- 复杂度：`O(N)` 内存评分 + 全表 DB 扫描（`is_public=1 OR user_id=? AND status=0`）
- 风险：知识量增长（1k→10k 条）后延迟线性上升，正文 longtext 拉取放大 IO

## 2. 压测指标与阈值

| 指标 | 定义 | 建议阈值 |
|---|---|---|
| 单次检索延迟（P50/P95） | `retrieve(userText, userId, careerId)` 端到端耗时 | P95 < 200ms |
| 召回命中率 | 预置 20 条「金标准」问答，命中 Top3 的比例 | ≥ 80% |
| 峰值内存 | 单次检索驻留内存（知识内容拷贝） | 可控，无 OOM |
| 超大文本 | 单条正文 >10KB 的截断正确性 | 200 字截断不报错 |

## 3. 测试数据准备（人工执行）

```sql
-- 造数：公开知识 60% / 本人(user_id=1) 30% / 他人(user_id=99) 10%
-- 目标规模 1k / 5k / 10k 三档，分三批插入
-- 标签建议覆盖 JVM,MySQL,Redis,Vue,测试,算法,产品,数据,运营,HR 等
INSERT INTO knows_knowledge(title, content, tags, source, status, user_id, is_public, career_id, create_time)
SELECT CONCAT('压测知识-', n),
       REPEAT(CONCAT('JVM 内存模型 线程安全 MySQL 索引优化 Redis 缓存 ', n), 20),  -- 正文约 400 字
       ELT(1 + MOD(n, 10), 'JVM','MySQL','Redis','Vue','测试','算法','产品','数据','运营','HR'),
       'rag-press-test', '0',
       ELT(1 + MOD(n, 10), 0, 1, 1, 0, 99, 0, 1, 0, 0, 1),   -- 混合归属
       ELT(1 + MOD(n, 2), '0', '1'),
       MOD(n, 8) + 1, NOW()
FROM (SELECT 1 n UNION SELECT 2 ... UNION SELECT N) t;
-- 抽查：SELECT COUNT(*) FROM knows_knowledge WHERE source='rag-press-test';
```

> 造数脚本用递归/序列表生成 N 行，按目标规模调整。测试前记录基线知识总量。

## 4. 测试用例

**用例 A：归属过滤正确性**（非性能，功能校验）
1. 普通用户查询含「JVM」文本 → 结果仅含 公开(is_public=1) 或 user_id=本人 条目
2. 确认 **不会** 召回 user_id=99 的他人私密知识
3. admin / 知识管理员不受行级限制（`OwnerAccess.canManagePublic()`）

**用例 B：职业加权**
1. career_id=1（Java后端）会话提问「JVM 内存模型」→ 命中职业=1 的知识应排在跨职业知识前

**用例 C：延迟随知识量曲线**
1. 在 1k / 5k / 10k 三档下各执行 100 次 `retrieve`（固定查询词 5 个）
2. 记录 P50/P95、单次最大耗时，绘制延迟曲线
3. 判定：P95 < 200ms 为通过；> 500ms 需进入升级路径

**用例 D：边界输入**
1. 空串 / 纯停用词（「请问面试一下」）→ 返回空 List，无异常
2. 单字输入（「J」「v」）→ 被 `t.length()==1` 过滤，返回空
3. 无命中关键词 → 返回空，Prompt 不拼接 RAG 段

## 5. 执行方式（人工）

无现成接口暴露检索结果时，用以下任一方式采集：

- **方式一（推荐）**：临时在后端 `retrieve` 方法加 `log.info` 打印耗时（`System.currentTimeMillis()`），发真实聊天消息采集；测完移除
- **方式二**：单元测试直调 `KeywordRetriever.retrieve`（需构造 Spring 上下文 + 造数库）
- **方式三**：监控工具（如 SkyWalking）采集 `/knows/chat/send` 中 RAG 段耗时

> 压测需在**造数库**执行，勿在生产库留下 `rag-press-test` 数据（测试后 `DELETE FROM knows_knowledge WHERE source='rag-press-test';`）。

## 6. 结论判定与升级路径

| 结果 | 处置 |
|---|---|
| P95 < 200ms 且命中率 ≥ 80% | 现状可用，维持关键词召回 |
| P95 200~500ms | 优化一：SQL 下推（仅 title/tags LIKE 命中的行进内存评分，避免全表拉正文） |
| P95 > 500ms 或 命中率 < 80% | 升级向量检索：`text-embedding-v2`（已在 dashscope 配置）生成向量 → Redis 向量库/MySQL 向量检索，**仅替换 `KeywordRetriever.retrieve` 内部实现，上层 `AiServiceImpl` 接口不变** |

---

*本方案由人工执行验证；若需自动压测脚本，可后续以 JUnit + 造数 SQL 落成回归用例。*
