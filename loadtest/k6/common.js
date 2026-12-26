import { Counter, Rate, Trend } from 'k6/metrics';
import { fail } from 'k6';

/**
 * Knows k6 隔离压测公共工具模块
 *
 * 所有环境配置与凭证均通过环境变量注入（严禁硬编码真实 Token 或模型 Key）：
 * - BASE_URL: API 网关或后端地址，例如 http://127.0.0.1:8080
 * - ACTUATOR_URL: 内网 Actuator 地址（可选），例如 http://127.0.0.1:9090；置空跳过
 * - TOKEN / TOKENS: 单用户或逗号分隔的多用户 JWT 列表（用于模拟多用户并发）
 * - SESSION_ID / SESSION_IDS: 预置会话 ID 或逗号分隔池
 * - TURN_ID / TURN_IDS: 预置回合 ID 或逗号分隔池
 * - CLIENT_TYPE: 可选端标识（web / admin / mini_program），默认 web
 */

export const BASE_URL = (__ENV.BASE_URL || 'http://127.0.0.1:8080').replace(/\/+$/, '');
export const ACTUATOR_URL = (__ENV.ACTUATOR_URL !== undefined
  ? __ENV.ACTUATOR_URL
  : 'http://127.0.0.1:9090'
).replace(/\/+$/, '');
export const CLIENT_TYPE = __ENV.CLIENT_TYPE || 'web';

// ---- 跨场景统一自定义指标 ----
export const knowsRateLimitedCounter = new Counter('knows_k6_rate_limited_total');
export const knowsRateLimitedRate = new Rate('knows_k6_rate_limited_rate');
export const knowsConflictCounter = new Counter('knows_k6_turn_conflict_total');
export const knowsServerErrorRate = new Rate('knows_k6_server_error_rate');
export const knowsBizErrorRate = new Rate('knows_k6_biz_error_rate');
export const knowsLatencyTrend = new Trend('knows_k6_endpoint_duration_ms', true);

/** 解析逗号/换行分隔的环境变量池 */
export function parseEnvList(multiKey, singleKey) {
  const rawMulti = __ENV[multiKey];
  if (rawMulti && rawMulti.trim().length > 0) {
    return rawMulti
      .split(/[\r\n,]+/)
      .map((s) => s.trim())
      .filter(Boolean);
  }
  const rawSingle = singleKey ? __ENV[singleKey] : '';
  if (rawSingle && rawSingle.trim().length > 0) {
    return [rawSingle.trim()];
  }
  return [];
}

export const TOKEN_POOL = parseEnvList('TOKENS', 'TOKEN');
export const SESSION_POOL = parseEnvList('SESSION_IDS', 'SESSION_ID');
export const TURN_POOL = parseEnvList('TURN_IDS', 'TURN_ID');

/** 校验必选凭证池（缺省时立即中止，避免无意义 401 刷屏） */
export function assertTokenPool() {
  if (TOKEN_POOL.length === 0) {
    fail(
      '缺少鉴权令牌：请通过环境变量 TOKEN 或 TOKENS（逗号分隔）传入隔离压测账号的 JWT，严禁在脚本中硬编码。'
    );
  }
}

/** 校验 AI 回合压测的 Mock 隔离确认开关，防止误烧真实模型额度 */
export function assertMockAiGuard() {
  if (__ENV.MOCK_AI_CONFIRMED !== 'true') {
    fail(
      '安全阻断：AI 回合压测严禁直连真实模型供应商！请确认目标环境已切换至 Mock AI 网关后，显式传入 -e MOCK_AI_CONFIRMED=true 再执行。'
    );
  }
}

/** 按 VU 编号确定性轮询选择池内元素 */
export function pickFromPool(pool, vuNumber, offset = 0) {
  if (!pool || pool.length === 0) {
    return '';
  }
  const idx = Math.abs((vuNumber - 1 + offset) % pool.length);
  return pool[idx];
}

export function pickToken(vuNumber) {
  return pickFromPool(TOKEN_POOL, vuNumber);
}

export function pickSessionId(vuNumber, offset = 0) {
  return pickFromPool(SESSION_POOL, vuNumber, offset);
}

export function pickTurnId(vuNumber, offset = 0) {
  return pickFromPool(TURN_POOL, vuNumber, offset);
}

/** 生成可追踪的 k6 压测 Trace-Id */
export function makeTraceId(prefix, vu, iter) {
  const ts = Date.now().toString(36);
  return `k6-${prefix}-${vu}-${iter}-${ts}`;
}

/** 生成幂等键（用于回合提交与幂等重放验证） */
export function makeIdempotencyKey(prefix, vu, iter) {
  return `k6-idemp-${prefix}-${vu}-${iter}-${Date.now().toString(36)}`;
}

/** 构造带鉴权与 Trace-Id 的请求头 */
export function authHeaders(token, extra = {}) {
  const headers = {
    Accept: 'application/json',
    'X-Client-Type': CLIENT_TYPE,
    ...extra,
  };
  if (token) {
    headers.Authorization = token.startsWith('Bearer ') ? token : `Bearer ${token}`;
  }
  return headers;
}

/** 安全解析 JSON 响应体（兼容 SSE 文本流或空响应） */
export function safeJson(res) {
  if (!res || !res.body || typeof res.body !== 'string') {
    return null;
  }
  const trimmed = res.body.trim();
  if (!trimmed.startsWith('{') && !trimmed.startsWith('[')) {
    return null;
  }
  try {
    return JSON.parse(trimmed);
  } catch (_) {
    return null;
  }
}

/**
 * 统一解析 Knows 响应状态（同时兼容 M3 统一错误信封与 RuoYi AjaxResult）
 *
 * M3 错误信封: { code: "RATE_LIMITED", message: "...", data: null, traceId: "..." }
 * AjaxResult 成功: { code: 200, msg: "操作成功", data: ... } 或 TableDataInfo { code: 200, rows: [...], total: N }
 */
export function classifyResponse(res) {
  const status = res ? res.status : 0;
  const body = safeJson(res);
  const rawCode = body && body.code !== undefined ? body.code : null;
  const errorCode = typeof rawCode === 'string' ? rawCode : null;
  const numericCode = typeof rawCode === 'number' ? rawCode : null;

  const isRateLimited =
    status === 429 ||
    errorCode === 'RATE_LIMITED' ||
    errorCode === 'AI_CONCURRENCY_LIMITED' ||
    errorCode === 'AI_BUDGET_EXCEEDED';
  const isConflict = status === 409 || errorCode === 'TURN_CONFLICT';
  const isServerError = status === 0 || status >= 500;
  const isHttpOk = status >= 200 && status < 300;
  const isBizOk = isHttpOk && (numericCode === null || numericCode === 200);

  return {
    status,
    body,
    errorCode,
    numericCode,
    isRateLimited,
    isConflict,
    isServerError,
    isHttpOk,
    isBizOk,
  };
}

/** 统一记录限流 / 冲突 / 5xx / 业务异常与端点耗时指标 */
export function recordResponseMetrics(res, { endpoint = 'unknown', allowConflict = false, allowRateLimit = true } = {}) {
  const info = classifyResponse(res);
  if (res && res.timings && typeof res.timings.duration === 'number') {
    knowsLatencyTrend.add(res.timings.duration, { endpoint });
  }
  knowsRateLimitedRate.add(info.isRateLimited ? 1 : 0);
  if (info.isRateLimited) {
    knowsRateLimitedCounter.add(1, { endpoint });
  }
  if (info.isConflict) {
    knowsConflictCounter.add(1, { endpoint });
  }
  knowsServerErrorRate.add(info.isServerError ? 1 : 0);

  const acceptable =
    info.isBizOk ||
    (allowConflict && info.isConflict) ||
    (allowRateLimit && info.isRateLimited);
  knowsBizErrorRate.add(acceptable ? 0 : 1);

  return info;
}

/** 解析数值型环境变量，带安全默认值 */
export function envInt(name, fallback) {
  const raw = __ENV[name];
  if (raw === undefined || raw === '') return fallback;
  const parsed = parseInt(raw, 10);
  return Number.isFinite(parsed) ? parsed : fallback;
}

export function envFloat(name, fallback) {
  const raw = __ENV[name];
  if (raw === undefined || raw === '') return fallback;
  const parsed = parseFloat(raw);
  return Number.isFinite(parsed) ? parsed : fallback;
}

/** 构造默认阈值对象并允许按场景覆盖 */
export function buildThresholds(overrides = {}) {
  const maxErrRate = envFloat('MAX_SERVER_ERR_RATE', 0.005);
  const max429Rate = envFloat('MAX_429_RATE', 0.05);
  return {
    knows_k6_server_error_rate: [`rate<${maxErrRate}`],
    knows_k6_rate_limited_rate: [`rate<${max429Rate}`],
    ...overrides,
  };
}
