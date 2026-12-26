# Knows k6 隔离压测套件与限流拐点定档指南

本目录提供面向 Knows M5 生产化验收的三套 **k6 隔离压测脚本**，全部通过环境变量注入目标地址与测试凭证，严禁在脚本中硬编码任何 Token、密码或真实模型 API Key，且严禁在压测中消耗真实 DashScope / 第三方大模型额度。

## 1. 脚本清单

| 文件 | 目标场景 | 并发规模 | 是否触发 AI 上游 | 关键指标与阈值 |
|---|---|---|---|---|
| [common.js](common.js) | 公共鉴权、多账号池轮询、错误信封解析、指标与安全护栏 | 公共库 | 否 | `knows_k6_server_error_rate`、`knows_k6_rate_limited_rate` |
| [scenario-online-1000.js](scenario-online-1000.js) | 1000 在线混合读/列表/健康/历史请求 | 默认 1000 VUs | 否（纯读） | 列表 P95 < 500ms、历史 P95 < 800ms、5xx < 0.5%、429 < 5% |
| [scenario-sse-300.js](scenario-sse-300.js) | 300 并发回合事件订阅（200 SSE 断线续传 + 100 小程序增量轮询） | 默认 300 VUs | 否（回放预置回合） | SSE 续传成功率 > 95%、轮询 P95 < 400ms、`lastSeq` 单调不减 > 99% |
| [scenario-ai-turns-100.js](scenario-ai-turns-100.js) | 100 并发 AI 回合提交幂等、409 冲突与 429 限流拐点探测 | 默认 100 VUs | **仅限 Mock AI 网关** | 幂等重放复用率 > 98%、提交 P95 < 600ms、5xx < 1% |

---

## 2. 隔离压测环境准备

### 2.1 硬性隔离要求（严禁烧真实额度）

1. **独立环境**：压测必须针对独立预发/压测栈（独立 MySQL、Redis core/cache、MinIO、Qdrant），不得直连生产库或生产 Redis。
2. **Mock AI 网关**：运行 `scenario-ai-turns-100.js` 前，后端必须接入本地/内网 Mock AI 网关（例如 OpenAI 兼容 Mock Server，固定返回轻量流式 SSE 片段与模拟延迟 200~500ms），并关闭真实供应商计费调用。脚本内置硬守卫：未传入 `-e MOCK_AI_CONFIRMED=true` 会立即拒绝启动。
3. **测试账号与数据池**：
   - 准备 20~50 个压测专用用户（避免单用户 `max-sse-per-user=3` / 单用户 AI 并发槽 `max-user-concurrency=2` 过早拦截导致看不到实例级拐点），获取其访问令牌拼成逗号分隔的 `TOKENS` 环境变量；
   - 为每个压测账号预创建至少 1 个进行中会话（`SESSION_IDS`），并为 `scenario-sse-300.js` 预先生成若干带事件流的回合 ID（`TURN_IDS`）；
   - 如需验证单机 300 SSE 连接上限而不触发单用户 3 连接上限，至少准备 100 个不同用户的令牌，或在压测环境临时调大 `KNOWS_TURN_MAX_SSE_USER`。

### 2.2 安装 k6

- **macOS**：`brew install k6`
- **Windows**：`winget install k6 --source winget` 或 `choco install k6`
- **Linux / 容器**：可直接使用官方镜像 `docker run --rm -i --network host grafana/k6 run - < loadtest/k6/scenario-online-1000.js`

---

## 3. 运行示例

> 以下示例均通过当前终端临时环境变量注入凭证，不写入文件、不提交仓库。

### 3.1 1000 在线混合读压测

```bash
export BASE_URL="http://127.0.0.1:8080"
export ACTUATOR_URL="http://127.0.0.1:9090"
export TOKENS="<jwt_user_1>,<jwt_user_2>,<jwt_user_3>"
export SESSION_IDS="<session_id_1>,<session_id_2>"

k6 run \
  -e BASE_URL="$BASE_URL" \
  -e ACTUATOR_URL="$ACTUATOR_URL" \
  -e TOKENS="$TOKENS" \
  -e SESSION_IDS="$SESSION_IDS" \
  loadtest/k6/scenario-online-1000.js
```

Windows PowerShell 5.1 示例：

```powershell
$env:BASE_URL = "http://127.0.0.1:8080"
$env:ACTUATOR_URL = "http://127.0.0.1:9090"
$env:TOKENS = "<jwt_user_1>,<jwt_user_2>"
$env:SESSION_IDS = "<session_id_1>,<session_id_2>"

k6 run -e BASE_URL=$env:BASE_URL -e ACTUATOR_URL=$env:ACTUATOR_URL `
  -e TOKENS=$env:TOKENS -e SESSION_IDS=$env:SESSION_IDS `
  loadtest/k6/scenario-online-1000.js
```

### 3.2 300 并发 SSE 与增量轮询断线续传压测

```bash
k6 run \
  -e BASE_URL="$BASE_URL" \
  -e TOKENS="$TOKENS" \
  -e TURN_IDS="1001,1002,1003" \
  -e SSE_VUS=200 \
  -e POLL_VUS=100 \
  -e RESUME_ROUNDS=3 \
  loadtest/k6/scenario-sse-300.js
```

### 3.3 100 并发 AI 回合提交幂等与限流拐点探测（仅 Mock AI）

```bash
k6 run \
  -e MOCK_AI_CONFIRMED=true \
  -e BASE_URL="$BASE_URL" \
  -e TOKENS="$TOKENS" \
  -e SESSION_IDS="$SESSION_IDS" \
  -e CONFLICT_SESSION_ID="<hot_session_id>" \
  -e CANCEL_AFTER_SUBMIT=true \
  loadtest/k6/scenario-ai-turns-100.js
```

如需导出原始指标用于拐点画图，可追加 `--summary-export=loadtest-summary.json`（注意勿将压测输出文件提交到 git）。

---

## 4. 拐点按 80% 定档限流阈值方法

Knows 的应用层分布式限流（`knows.rate-limit.rules.*`，返回 `HTTP 429 RATE_LIMITED`）与 `sys_role` 业务配额完全正交。生产限流阈值不应拍脑袋填写，而应按以下四步基于隔离压测拐点定档：

### 第 1 步：摸清无业务限流下的真实系统拐点（`Q_knee`）

1. 在隔离压测环境中临时关闭或放宽应用层限流（`KNOWS_RATE_LIMIT_ENABLED=false`），同时开启 Prometheus 抓取 `/actuator/prometheus`。
2. 逐级阶梯加压运行 `scenario-online-1000.js`、`scenario-sse-300.js`、`scenario-ai-turns-100.js`。
3. 记录**首个触发以下任一红线**时的稳态吞吐量 / 并发数作为真实拐点 `Q_knee`：
   - API 读接口 P95 延迟超过 `500ms`，或 AI 回合提交 P95 超过 `600ms`；
   - 5xx 错误率超过 `0.5%`；
   - `api` / `worker` 容器 CPU 持续高于 `75%` 或 GC 停顿明显抖动；
   - MySQL 活跃连接接近 `max_connections`（300）的 `80%` 或慢查询激增；
   - `redis-core` 内存占用超过上限 `75%` 或 `knows.queue.stream.pending` 持续单调上涨（消费跟不上生产）。

### 第 2 步：按 80% 安全系数定档生产总容量（`L_prod`）

```text
L_prod = floor(0.80 × Q_knee)
```

- 预留 20% 余量用于突发毛刺、定时任务叠加（如周报/投递提醒）、JVM GC 与容器滚动重启期间的单副本接管。

### 第 3 步：拆解到 Knows 各限流规则与并发槽

按 `ruoyi-backend/ruoyi-admin/src/main/resources/application.yml` 中的配置项映射定档：

| 配置项 / 规则 | 维度与故障策略 | 默认值 | 按拐点定档建议 |
|---|---|---|---|
| `knows.rate-limit.rules.auth` | 登录/短信防爆破，`FAIL_CLOSED` | `15 次 / 60s` | 保持低阈值安全防线，不随容量放宽 |
| `knows.rate-limit.rules.ai-turn` | 单用户 AI 回合提交，`FAIL_OPEN` | `20 次 / 60s` | `min(每分钟合理人工对话上限, floor(L_prod_turn / 预期同时活跃用户数))` |
| `knows.rate-limit.rules.upload` | 简历/知识上传，`FAIL_OPEN` | `10 次 / 60s` | 结合 `stream:task:resume` 与 `stream:task:rag-ingest` worker 消费速率的 80% 换算 |
| `knows.rate-limit.rules.rag` | 检索与评测触发，`FAIL_OPEN` | `30 次 / 60s` | 参考 Qdrant 查询 P95 拐点与 `candidate-limit=200` 下的 80% |
| `knows.rate-limit.rules.admin-write` | 管理端写操作，`FAIL_OPEN` | `30 次 / 60s` | 按后台并发管理运维峰值 1.5~2 倍预留 |
| `knows.turn.max-sse-per-instance` | 单 `api` 实例最大活跃 SSE | `300` | 取 `scenario-sse-300.js` 拐点连接数的 80%，并确保小于 Nginx `worker_connections` 与 Tomcat `max-threads` |
| `knows.ai.gateway.chat-concurrency` | AI 聊天并发信号量槽位 | `16` | 取上游供应商配额 RPM/TPM 与 `worker` `ai-turn` 并发度的 80% 下限 |

### 第 4 步：开启限流复测验收

1. 在压测环境恢复 `KNOWS_RATE_LIMIT_ENABLED=true` 并填入定档后的阈值。
2. 以 `1.2 × Q_knee` 的超载流量重跑对应脚本，验收三条硬标准：
   - 超载请求稳定返回 `HTTP 429`（`code: "RATE_LIMITED"` 或 `AI_CONCURRENCY_LIMITED`），**5xx 仍低于 0.5%**；
   - 未超限的正常用户请求 P95 保持在 SLA 以内，不被拖垮；
   - `redis-core` 内存与 `knows_task_outbox` 待投递数平稳收敛，无雪崩积压。

## 5. 关联文档

- 生产上线、应急与切流前验收流程见 [生产运维手册（PRODUCTION_RUNBOOK.md）](../../docs/ops/PRODUCTION_RUNBOOK.md)。
- 检索效果评测与向量压测基线见 [rag_pressure_test.md](../../docs/rag_pressure_test.md)。
