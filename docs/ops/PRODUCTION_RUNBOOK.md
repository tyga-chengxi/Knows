# Knows 生产运维手册（Production Runbook）

本手册面向 Knows 生产环境运维与发布值班，覆盖 **生产 Compose 首次上线、零停机滚动升级、回滚步骤、四大核心故障应急处置、备份恢复演练 SOP 与切流前检查清单**。

- 环境与 SQL 迁移明细见 [DEPLOY.md](../DEPLOY.md)；
- 隔离压测与 80% 拐点限流定档方法见 [loadtest/k6/README.md](../../loadtest/k6/README.md)；
- 统一错误码定义见 [contracts/errors.yaml](../../contracts/errors.yaml)；
- 待人工验证状态总表见 [当前支持范围.md](../status/当前支持范围.md)。

> **安全铁律**：所有命令均通过环境变量或受控 `.env` 文件注入凭据，禁止在文档、命令历史或受跟踪配置文件中写入明文口令/API Key；MySQL 命令行统一使用 `MYSQL_PWD` 环境变量传密。

---

## 1. 生产架构与端口隔离基线

Knows 采用 **单镜像双角色**（`api` / `worker` 共用 `knows-app:<tag>` 镜像）+ **存储与状态分离** 拓扑（基础编排见 [docker-compose.yml](../../docker-compose.yml)）：

| 服务 | Profile / 角色 | 宿主监听边界 | 持久化与关键约束 |
|---|---|---|---|
| `nginx` | 外部入口（TLS 终止建议前置云 LB 或反向代理） | `80/443` 对外 | 反代 `/prod-api/` -> `api:8080`，`proxy_buffering off`、`proxy_read_timeout 3600s`（见 [nginx.conf](../../docker/nginx/nginx.conf)） |
| `api` | `SPRING_PROFILES_ACTIVE=druid,dashscope,api` | `127.0.0.1:8080`（业务）+ 内网 `9090`（Actuator） | 仅处理 HTTP/SSE，`knows.worker.enabled=false`，不消费队列不跑定时任务 |
| `worker` | `SPRING_PROFILES_ACTIVE=druid,dashscope,worker` | **不发布任何宿主业务端口**；内网 `9090`（Actuator） | 消费 4 条 Redis Streams 并执行 `@Scheduled + ShedLock`；可水平扩容 |
| `mysql` | MySQL 8.4 | `127.0.0.1:3306` | `utf8mb4`、`max_connections=300`（见 [knows.cnf](../../docker/mysql/conf.d/knows.cnf)），生产须开启 binlog 以支持 PITR |
| `redis-core` | 队列/Outbox/配额/Redisson 锁/限流 | `127.0.0.1:6380` | `maxmemory-policy noeviction` + `appendonly yes`（见 [redis-core/redis.conf](../../docker/redis-core/redis.conf)），**严禁改为淘汰策略** |
| `redis-cache` | 缓存/验证码/会话缓存 | `127.0.0.1:6379` | `maxmemory-policy volatile-lru` + 无持久化（见 [redis-cache/redis.conf](../../docker/redis-cache/redis.conf)） |
| `minio` | 对象存储（4 个私有桶） | `127.0.0.1:9000` / `9001` | `knows-resume`、`knows-knowledge-src`、`knows-export`、`knows-asr-temp` 均禁止匿名读 |
| `qdrant` | 向量检索引擎 | `127.0.0.1:6333` / `6334` | 通过集合别名 `knows_chunks_active` 路由，支持蓝绿重建零停机切换 |
| 观测栈（Prometheus / Grafana / Alertmanager / Loki） | 内网监控（如启用生产 Overlay） | 仅 `127.0.0.1` 或内网 VPN | 抓取 `api:9090` 与 `worker:9090` 的 `/actuator/prometheus`，禁止暴露公网 |

---

## 2. 生产 Compose 首次上线

### 2.1 准备受控环境变量（`.env`）

1. 复制模板并收紧文件权限（`.env` 已被 `.gitignore` 忽略，严禁提交）：
   ```bash
   cp .env.example .env
   chmod 600 .env
   ```
   参考 [.env.example](../../.env.example) 将全部 `<__CHANGE_ME__>` 替换为高强度随机值，并核对生产必改项：
   - `TOKEN_SECRET`：随机 32+ 字节强密钥；
   - `KNOWS_AUTH_COOKIE_SECURE=true`（HTTPS 生产强制启用）；
   - `DRUID_CONSOLE_ENABLED=false`（生产默认关闭 Druid 控制台）；
   - `LOG_FORMAT=json`（开启单行 JSON 结构化日志供日志采集）；
   - `KNOWS_RATE_LIMIT_ENABLED=true`（按隔离压测 80% 拐点定档）；
   - `KNOWS_SMS_PROVIDER` / `KNOWS_WX_MP_PROVIDER`：切为真实通道并注入对应凭据，禁止生产保留 `stub`；
   - `KNOWS_AI_BUDGET_ENABLED=true`：首周建议先设 `KNOWS_AI_BUDGET_MODE=warn-only` 观察真实日消耗，稳定后切 `enforce`；
   - `KNOWS_IMAGE_TAG=vX.Y.Z`：固定明确语义化版本标签，避免浮动标签。
2. 校验 Compose 配置无语法或变量缺失：
   ```bash
   docker compose config -q
   ```

### 2.2 按依赖顺序冷启动与初始化

1. **先拉起底层存储与依赖服务**：
   ```bash
   docker compose up -d mysql redis-cache redis-core minio minio-init qdrant
   docker compose ps
   ```
   确认 `mysql`、`redis-cache`、`redis-core`、`minio`、`qdrant` 全部 `healthy`，且 `minio-init` 为 `Exited (0)`。
2. **人工执行 SQL 初始化与增量迁移**：
   - 按 [DEPLOY.md](../DEPLOY.md) 第 2 节顺序（① ~ ⑮）在目标 MySQL 8.4 实例执行初始化与增量脚本（务必首行 `set names utf8mb4;` 防字符集静默写坏）。
   - 执行只读体检脚本 `ruoyi-backend/sql/knows_diagnose_20260929.sql` 确认零缺失表、列、字典与权限。
3. **构建前端静态资源并启动 `api`、`worker` 与 `nginx`**：
   ```bash
   # 在构建机打包前端（也可通过 CI 制品同步至 vue/RuoYi-Vue3/dist）
   cd vue/RuoYi-Vue3 && pnpm install --frozen-lockfile && pnpm build:prod && cd ../..

   # 启动应用双角色与 Nginx
   docker compose --profile nginx up -d --build api worker nginx
   ```
4. **若使用外部生产 Compose Overlay / 观测栈**，再按对应 compose 文件叠加启动 Prometheus、Grafana、Alertmanager 与 Loki/Promtail。

### 2.3 首次上线核验命令

```bash
# 1) 应用探针与 Prometheus 指标端点（内网 9090 端口）
docker compose exec api curl -fsS http://127.0.0.1:9090/actuator/health/liveness
docker compose exec api curl -fsS http://127.0.0.1:9090/actuator/health/readiness
docker compose exec api curl -fsS http://127.0.0.1:9090/actuator/prometheus | grep -E 'knows_(ai|sse|queue|rag|ratelimit)_' | head -n 20

# 2) Redis 双实例策略隔离校验
docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" CONFIG GET maxmemory-policy
docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" CONFIG GET appendonly
docker compose exec redis-cache redis-cli --no-auth-warning -a "$REDIS_CACHE_PASSWORD" CONFIG GET maxmemory-policy

# 3) Qdrant 健康与别名校验
curl -fsS http://127.0.0.1:${QDRANT_HTTP_PORT:-6333}/readyz
curl -fsS http://127.0.0.1:${QDRANT_HTTP_PORT:-6333}/aliases

# 4) ShedLock 表与任务流消费组校验
docker compose exec -e MYSQL_PWD="$MYSQL_PASSWORD" mysql \
  mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -e "SELECT name, lock_until, locked_by FROM shedlock;"
```

---

## 3. 零停机滚动升级

升级遵循 **先备份 → 向前兼容增量 SQL → 先升 Worker → 滚动升 API → 刷新前端静态资源** 顺序。

### 3.1 升级前准备

1. **立即制作升级前全量快照**（作为回滚底牌）：
   ```bash
   ./scripts/ops/backup-all.sh --env-file .env --mode docker
   ```
2. **确认本次变更满足「展开-收缩」兼容约束**：新增表/列必须幂等且允许空值或带默认值，严禁在旧版 `api`/`worker` 仍在运行期间执行删列/改类型 DDL。
3. **预先构建或拉取新版本镜像**（保留上一版镜像标签不删除）：
   ```bash
   export PREV_IMAGE_TAG="v1.0.0"
   export KNOWS_IMAGE_TAG="v1.1.0"
   docker compose build api worker
   ```

### 3.2 分步滚动切流

1. **执行本次增量 SQL**（若有）：由 DBA / 运维人工在目标库执行幂等脚本并运行校验查询；若含新菜单/权限点，提示管理员重新登录生效。
2. **先升级 `worker`（天然无外部连接中断）**：
   ```bash
   docker compose up -d --no-deps worker
   docker compose logs --tail=100 worker
   ```
   - 确认新 `worker` 正常注册 `knows-worker` 消费组并正常处理新任务；旧 `worker` 优雅退出时未完成租约将由 `TaskRecovery` 经 `XAUTOCLAIM` 自动接管。
3. **滚动升级 `api`（多副本或双实例无缝替换）**：
   - 若部署 2+ 个 `api` 副本：
     ```bash
     # 扩容起新副本 -> 等待 readiness UP -> 摘除旧副本
     docker compose up -d --no-deps --scale api=2 --no-recreate api
     # 检查新容器健康状态全部为 healthy
     docker compose ps api
     ```
   - 若单机蓝绿切换：启动新版本容器后验证 `http://127.0.0.1:9090/actuator/health/readiness` 返回 `{"status":"UP"}`，切 Nginx upstream 至新实例并 `nginx -s reload`，待旧实例活跃 SSE（`knows_sse_active_connections`）自然回落（或客户端凭借 `Last-Event-ID` 自动续传至新实例）后停止旧实例。
4. **刷新前端静态文件与 Nginx**：
   ```bash
   # 将新前端 dist 原子替换至挂载目录后热重载配置
   docker compose exec nginx nginx -t
   docker compose exec nginx nginx -s reload
   ```
5. **升级后 15 分钟黄金观察**：关注 5xx 率、读/写 P95、`knows_sse_active_connections`、`knows_queue_outbox_pending`、`knows_ai_circuit_state` 与 `sys-error.log` 增量。

---

## 4. 回滚步骤

### 4.1 配置/功能开关秒级止血（无需重发镜像）

出现局部能力异常时，优先通过环境变量 + 容器重建快速降级止血：

| 异常现象 | 止血开关 | 效果 |
|---|---|---|
| Qdrant 抖动/检索异常 | `KNOWS_RAG_QDRANT_ENABLED=false` | 自动退化为 MySQL 关键词/全文检索路径，主链路无 5xx |
| 平台预算误拦正常流量 | `KNOWS_AI_BUDGET_MODE=warn-only` | 保留成本台账与告警，放行正常对话 |
| 限流阈值定档过严误杀 | 调大对应规则上限或临时 `KNOWS_RATE_LIMIT_ENABLED=false` | 立即解除误拦截，保留 `sys_role` 角色配额兜底 |
| 主模型供应商抖动 | `KNOWS_AI_FALLBACK_ENABLED=true`（已配备用 Key） | 首 token 前自动切备用 OpenAI 兼容供应商 |
| C 端新回合协议回退窗口 | `KNOWS_CHAT_LEGACY_SEND_ENABLED=true` | 保留旧 `/knows/chat/send` 兼容入口 |

### 4.2 应用镜像与前端制品回滚

```bash
# 1) 在 .env 中将 KNOWS_IMAGE_TAG 改回上一稳定版本（如 v1.0.0）
export KNOWS_IMAGE_TAG="v1.0.0"

# 2) 按 api -> worker 顺序回退（无需重建底层存储容器）
docker compose up -d --no-deps api worker
docker compose ps

# 3) 若前端静态包有变，恢复上一版 dist 目录并重载 Nginx
docker compose exec nginx nginx -s reload
```

### 4.3 数据层回滚原则

- **常规发布失败**：由于增量 SQL 严守幂等与向前兼容原则，回退应用镜像即可，**禁止直接 `DROP TABLE` 或 `DROP COLUMN`**。
- **严重数据误写 / 损坏**：
  1. 立即切维护页或暂停写流量（停止 `worker` 避免继续消费写库）；
  2. 使用升级前 `backup-all.sh` 生成的备份包，先在**隔离演练环境**通过 [restore-drill.sh](../../scripts/ops/restore-drill.sh) 验证校验和与数据完整度；
  3. 若需精确回退至误操作前一秒（PITR），基于 `mysql/binlog-position.txt` 中记录的 `binlog_file` 与 `binlog_position`，用 `mysqlbinlog --stop-datetime=...` 导出增量日志并在隔离库复核后再导入生产。

---

## 5. 核心故障应急处置 SOP

### 5.1 Redis core 满载（`noeviction` OOM）

**触发信号**：
- 日志报 `OOM command not allowed when used memory > 'maxmemory'`；
- `Outbox Relay` 持续报错、`knows_queue_outbox_pending` 飙升；
- Redisson 锁获取、限流（`auth` 为 `FAIL_CLOSED`）或回合事件流写入失败。

**排查步骤**：
```bash
# 1) 查看内存占用与策略
docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" INFO memory
docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" MEMORY STATS

# 2) 检查 4 条主 Stream 与 4 条 DLQ 长度及消费组积压
for s in stream:task:resume stream:task:weekly stream:task:ai-turn stream:task:rag-ingest; do
  echo "=== $s ==="
  docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" XLEN "$s"
  docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" XLEN "${s}:dlq"
  docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" XINFO GROUPS "$s"
done

# 3) 采样大键（注意：大实例用 --memkeys 控频，避免阻塞）
docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" --bigkeys -i 0.05
```

**应急处置**：
1. **绝对禁止**将 `redis-core` 改为 `allkeys-lru` / `volatile-lru`（会随机驱逐任务流、配额计数或锁导致状态错乱）。
2. **优先裁减已消费的历史 Stream 条目**：
   ```bash
   # 先确认 XINFO GROUPS 中 lag=0 或已确认游标安全，再做近似裁剪
   docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" \
     XTRIM stream:task:ai-turn MAXLEN ~ 10000
   ```
3. **清理已归档的 DLQ 死信流**（先导出留证，见 §5.2）。
4. **若是 `worker` 停摆导致流积压**：先拉起/扩容 `worker`（`docker compose up -d --scale worker=2`）消化积压；必要时在宿主机内存充足前提下临时调大 `maxmemory`（`CONFIG SET maxmemory <bytes>`）并同步更新配置文件。

---

### 5.2 DLQ 积压（`stream:task:*:dlq` 与 `knows_task` 死信）

**触发信号**：
- 告警 `DLQ 消息增长` 或 `knows.queue.tasks{outcome="dead"}` 持续上升；
- 用户反馈简历分析、周报生成或知识文档入库长期卡住。

**排查步骤**：
```bash
# 1) 查看死信流首尾样本
docker compose exec redis-core redis-cli --no-auth-warning -a "$REDIS_CORE_PASSWORD" \
  XRANGE stream:task:resume:dlq - + COUNT 10

# 2) 查询 MySQL 真源表：死信任务、失败 Outbox 与最近重试异常栈
docker compose exec -e MYSQL_PWD="$MYSQL_PASSWORD" mysql \
  mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -e "
SELECT task_id, task_key, task_type, status, attempt_count, max_attempts, update_time
FROM knows_task
WHERE status IN ('DEAD', 'FAILED', 'RETRY_WAIT')
ORDER BY update_time DESC LIMIT 20;

SELECT outbox_id, task_id, stream_key, status, retry_count, available_at
FROM knows_task_outbox
WHERE status = 'FAILED'
ORDER BY outbox_id DESC LIMIT 20;

SELECT attempt_id, task_id, attempt_no, status, LEFT(error_msg, 200) AS err, finished_at
FROM knows_task_attempt
ORDER BY attempt_id DESC LIMIT 20;
"
```

**应急处置**：
1. **先修根因再重放**：根据 `knows_task_attempt.error_msg` 区分根因（外部 AI 欠费/超时、MinIO 不可达、Qdrant 断开、或损坏 PDF 毒丸数据）。
2. **业务入口优先重放**：
   - 知识库文档入库失败：通过管理端接口 `POST /knows/knowledge/documents/{docId}/retry` 安全重试；
   - 简历分析失败：引导用户或管理员在简历页点击「重新生成」。
3. **批量系统级恢复（需 DBA 复核）**：对因临时基础设施故障进入 `FAILED` 的 `knows_task_outbox`，确认任务具备 `uk_task_key` 幂等保障且根因已消除后，将其状态重置为 `NEW`、`retry_count=0`、`available_at=NOW()`，由 `TaskOutboxRelay` 重新投递。
4. **毒丸隔离**：对确认为不可恢复输入（如加密/损坏 PDF）的死信记录，归档其 `task_id` 与负载后从 `:dlq` 裁剪，防止告警常亮。

---

### 5.3 AI 熔断 / 上游异常 / 预算触线

**触发信号**：
- `knows.ai.circuit.state` 进入 `OPEN`（Resilience4j 按 `provider:capability` 隔离，默认 `circuit-failure-rate=50%`、`circuit-open-seconds=30s`）；
- 返回 `AI_UPSTREAM_TIMEOUT`（504）、`AI_UPSTREAM_UNAVAILABLE`（503）、`AI_MID_STREAM_FAILED`（502）或 `AI_BUDGET_EXCEEDED`（429）。

**排查步骤**：
1. 查 Prometheus 指标 `knows_ai_circuit_state`、`knows_ai_requests_total{outcome!="success"}`、`knows_ai_fallback_total`、`knows_ai_cost_micros_total`。
2. 按报错响应中的 `traceId` 检索 `knows-ai.log` / `sys-error.log`，判断是 DashScope 超时、鉴权/余额不足，还是平台日/月成本预算触线。
3. 查询当日成本台账（需只读核对）：
   ```bash
   docker compose exec -e MYSQL_PWD="$MYSQL_PASSWORD" mysql \
     mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -e "
   SELECT provider, model, capability, COUNT(*) AS calls,
          SUM(total_tokens) AS tokens, ROUND(SUM(cost_micros)/1000000, 4) AS cost_rmb
   FROM knows_ai_usage_ledger
   WHERE create_time >= CURDATE()
   GROUP BY provider, model, capability;
   "
   ```

**应急处置**：
1. **启用备用供应商**：若 DashScope 区域性故障且已预备备用供应商，确保 `.env` 中 `KNOWS_AI_FALLBACK_ENABLED=true` 且 `AI_FALLBACK_BASE_URL` / `AI_FALLBACK_API_KEY` / `AI_FALLBACK_MODEL` 已注入，重启 `api`/`worker` 生效（Resilience4j 将在首 token 前失败时自动路由至备用通道）。
2. **非核心 AI 环节降级减负**：
   - 关闭模型意图分类（`knows.intent.llm-enabled=false`），保留规则命中 + 兜底；
   - 关闭重排精排（`knows.rag.rerank-enabled=false`），直出混合粗排结果，降低延迟与模型并发压力。
3. **成本预算误触发处理**：确认无异常刷量攻击后，可将 `KNOWS_AI_BUDGET_MODE` 临时调为 `warn-only` 或上调 `KNOWS_AI_BUDGET_DAILY_MICROS`，同时检查 `knows.rate-limit.rules.ai-turn` 防刷是否生效。
4. **熔断自动恢复观测**：Resilience4j 在 `OPEN` 持续 30s 后会自动进入 `HALF_OPEN` 放行探测请求；待上游恢复正常后确认 `knows_ai_circuit_state` 回到 `CLOSED`。

---

### 5.4 Qdrant 异常（不可达 / 超时 / 向量与 MySQL 漂移）

**触发信号**：
- `knows.rag.degraded` 激增，接口携带 `RAG_DEGRADED` 提示；
- `GET /readyz` 非 200 或容器频繁 OOM 重启；
- 知识库问答命中率骤降。

**排查步骤**：
```bash
# 1) 检查 Qdrant 健康、别名与集合点数
curl -fsS http://127.0.0.1:${QDRANT_HTTP_PORT:-6333}/readyz
curl -fsS http://127.0.0.1:${QDRANT_HTTP_PORT:-6333}/aliases
curl -fsS http://127.0.0.1:${QDRANT_HTTP_PORT:-6333}/collections/knows_chunks_v1

# 2) 对比 MySQL 活跃切片数与 Qdrant points_count 是否漂移
docker compose exec -e MYSQL_PWD="$MYSQL_PASSWORD" mysql \
  mysql -u"$MYSQL_USER" "$MYSQL_DATABASE" -e "
SELECT COUNT(*) AS active_chunks FROM knows_knowledge_chunk WHERE del_flag = '0';
SELECT collection_name, alias_name, status, update_time FROM knows_rag_collection_state;
"

# 3) 查看 Qdrant 容器日志与磁盘余量
docker compose logs --tail=100 qdrant
df -h
```

**应急处置**：
1. **确认自动降级兜底**：Knows `HybridRagEngine` 在 Qdrant 不可用时会自动降级至 MySQL `ngram` FULLTEXT 关键词检索（零 5xx），无需停服；如 Qdrant 持续超时拖慢请求，可临时设 `KNOWS_RAG_QDRANT_ENABLED=false` 彻底绕过网络等待。
2. **恢复 Qdrant 服务**：修复磁盘/内存限制后重启 `docker compose restart qdrant`；若存储目录损坏，先用最新备份包中的 Qdrant 快照按 [restore-drill.sh](../../scripts/ops/restore-drill.sh) 同款接口上传恢复集合并重建别名 `knows_chunks_active`。
3. **数据一致性对账与无损重建**：
   - 轻微漏写/漂移：使用管理员账号（role 1/3，需 `knows:rag:reconcile` 权限）调用 `POST /knows/knowledge/reconcile` 执行 MySQL 与 Qdrant 增量对账补齐；
   - 大面积失真或切换 Embedding 模型：调用 `POST /knows/knowledge/reindexVector` 触发异步版本集合重建，后台构建新版本集合完成后原子切换 `knows_chunks_active` 别名，全程不中断在线检索。

---

## 6. 备份与隔离恢复演练 SOP

### 6.1 自动化备份调度

Knows 提供跨平台自动化全量备份脚本，覆盖 **MySQL 8.4 全量 + binlog 位点、MinIO 私有桶归档、Qdrant 快照与别名、SHA256 校验和及过期清理**：

- Linux / 容器宿主机：[scripts/ops/backup-all.sh](../../scripts/ops/backup-all.sh)
- Windows 运维封装：[scripts/ops/backup-all.ps1](../../scripts/ops/backup-all.ps1)

**推荐 Linux cron（每日 03:00 执行，日志落专用目录并按 `BACKUP_RETENTION_DAYS=7` 滚动清理）**：

```cron
0 3 * * * cd /opt/knows && /opt/knows/scripts/ops/backup-all.sh --env-file /opt/knows/.env --mode docker --backup-root /var/backups/knows >> /var/log/knows-backup.log 2>&1
```

**Windows 计划任务 / 手工触发示例**：

```powershell
.\scripts\ops\backup-all.ps1 -EnvFile .env -Mode docker -BackupRoot D:\backups\knows
```

> **异地容灾建议**：每日本地备份校验和生成后，建议由独立同步任务将 `${BACKUP_ROOT}/<backupId>` 同步至异地对象存储或离线存储介质，避免单机磁盘损坏导致备份同毁。

### 6.2 定期隔离恢复演练（每月 / 重大发布前必做）

使用 [scripts/ops/restore-drill.sh](../../scripts/ops/restore-drill.sh) 将最新备份恢复至**完全隔离的演练实例**（禁止直连生产）：

1. 启动独立端口的演练 MySQL 8.4、MinIO 与 Qdrant 实例（确保与生产主机/端口/库名不同）。
2. 注入隔离演练环境变量（`DRILL_ISOLATED_CONFIRMED=true` 及全部 `DRILL_*` 凭据）并执行：
   ```bash
   DRILL_ISOLATED_CONFIRMED=true \
   DRILL_MYSQL_HOST=127.0.0.1 DRILL_MYSQL_PORT=13306 DRILL_MYSQL_DATABASE=knows_drill \
   DRILL_MYSQL_USER=knows DRILL_MYSQL_PASSWORD="${DRILL_MYSQL_PASSWORD}" \
   DRILL_MINIO_ENDPOINT=http://127.0.0.1:19000 \
   DRILL_MINIO_ROOT_USER="${DRILL_MINIO_ROOT_USER}" DRILL_MINIO_ROOT_PASSWORD="${DRILL_MINIO_ROOT_PASSWORD}" \
   DRILL_QDRANT_URL=http://127.0.0.1:16333 \
   ./scripts/ops/restore-drill.sh --backup-root /var/backups/knows
   ```
3. **验收标准**：
   - `SHA256SUMS` 校验 100% 通过；
   - MySQL 逐表行数、MinIO 各私有桶对象数、Qdrant 各集合向量点数与备份基线 **零差异**；
   - 实测 RTO ≤ 目标值（默认 30 分钟 / `1800s`），确认 `binlogPitrAvailable` 状态符合 RPO 要求；
   - 归档生成的 `drill-report-<backupId>-*.md` 与 `.json` 至运维审计目录，清理临时演练容器。

---

## 7. 切流前检查清单（Pre-Cutover Checklist）

正式对外开放流量前，逐项勾选签字；任一阻断项未通过不得切流：

### 7.1 安全与凭据基线

- [ ] `.env` 中无任何 `<__CHANGE_ME__>` 占位符，`chmod 600 .env` 且未进入 git 跟踪；
- [ ] `node scripts/run-guards.mjs` 全部 PASS（密钥守卫、契约漂移、RBAC 一致性、文档断链全绿）；
- [ ] `KNOWS_AUTH_COOKIE_SECURE=true`（HTTPS 生产），`DRUID_CONSOLE_ENABLED=false`；
- [ ] `KNOWS_SMS_PROVIDER` 与 `KNOWS_WX_MP_PROVIDER` 已退出 `stub` 模式并完成真实通道联调；
- [ ] Actuator 端口（`MANAGEMENT_PORT=9090`）及 MySQL/Redis/MinIO/Qdrant/Grafana/Prometheus 仅监听内网或 `127.0.0.1`，公网不可直连；
- [ ] MinIO 4 个业务桶全部为私有权限（匿名访问返回 403），`knows-asr-temp` 已配置 1 天生命周期清理。

### 7.2 数据与存储就绪

- [ ] SQL ① ~ ⑮ 已在目标 MySQL 8.4 库执行并通过 `knows_diagnose_20260929.sql` 体检；
- [ ] MySQL 8.4 已开启 binlog（`SELECT @@GLOBAL.log_bin;` = `1`）以支持 PITR；
- [ ] `redis-core` 确认为 `noeviction` + `appendonly yes`，`redis-cache` 确认为 `volatile-lru`；
- [ ] Qdrant `/readyz` 正常，`knows_chunks_active` 别名已就绪且完成一次 `POST /knows/knowledge/reconcile` 零漂移校验。

### 7.3 可观测、限流与成本护栏

- [ ] `LOG_FORMAT=json` 已生效，日志不含明文密码/Token/真实简历敏感内容；
- [ ] Prometheus 已正常抓取 `api` 与 `worker` 指标，Grafana 面板有数据，Alertmanager 通知渠道（`ALERT_WEBHOOK_URL`）测试告警可达；
- [ ] 隔离压测三场景（1000 在线混合读 / 300 并发 SSE 与轮询 / 100 并发 Mock AI 回合提交）已按 [loadtest/k6/README.md](../../loadtest/k6/README.md) 完成，且 `knows.rate-limit.rules.*` 与 `max-sse-per-instance` 已按拐点 **80%** 完成定档；
- [ ] 平台成本预算护栏（`knows.ai.budget.*`）与角色配额（`knows_api_quota`）均已核对。

### 7.4 备份与回滚就绪

- [ ] 定时备份任务已部署，且已完成至少一次 [backup-all.sh](../../scripts/ops/backup-all.sh) + [restore-drill.sh](../../scripts/ops/restore-drill.sh) 隔离演练并留存 RTO/RPO 报告；
- [ ] 当前稳定版本镜像标签与上一回滚版本镜像已在宿主机就位，值班人与回滚决策链已明确。
