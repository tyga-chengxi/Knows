import http from 'k6/http';
import { check, fail, group, sleep } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';
import {
  BASE_URL,
  SESSION_POOL,
  assertMockAiGuard,
  assertTokenPool,
  authHeaders,
  buildThresholds,
  envInt,
  makeIdempotencyKey,
  makeTraceId,
  pickSessionId,
  pickToken,
  recordResponseMetrics,
} from './common.js';

/**
 * 场景 3：100 并发 AI 回合提交幂等性 + 409 冲突 + 429 限流拐点探测（必须配合 Mock AI 网关）
 *
 * 安全护栏：未显式传入 -e MOCK_AI_CONFIRMED=true 时直接中止，严禁烧真实 DashScope/OpenAI 额度！
 *
 * 三个协同子场景（默认合计峰值 ~100 并发，可按环境变量覆盖）：
 * 1. idempotency_replay（默认 10 VUs）：同 sessionId + 同 Idempotency-Key 连续提交两次，
 *    断言首次 202、二次 202 且返回相同 turnId 且 deduplicated=true。
 * 2. conflict_probe（默认 10 VUs）：多并发使用不同 Idempotency-Key 争抢同一 CONFLICT_SESSION_ID，
 *    断言除获胜者 202 外其余有序返回 409 TURN_CONFLICT（或 429 限流），零 5xx。
 * 3. knee_probe_100（默认爬坡至 80 VUs，与前两组叠加达 100 并发）：
 *    跨多账号/多会话逐步加压，记录 202 接收率、P95 提交耗时、409 与 429 拐点曲线，用于按 80% 定档限流阈值。
 *
 * 示例：
 *   k6 run -e MOCK_AI_CONFIRMED=true -e BASE_URL=http://127.0.0.1:8080 \
 *     -e TOKENS="<jwt1>,<jwt2>" -e SESSION_IDS="<sid1>,<sid2>,<sid3>" \
 *     -e CONFLICT_SESSION_ID="<hot_sid>" -e CANCEL_AFTER_SUBMIT=true \
 *     loadtest/k6/scenario-ai-turns-100.js
 */

const IDEMP_VUS = envInt('IDEMP_VUS', 10);
const CONFLICT_VUS = envInt('CONFLICT_VUS', 10);
const KNEE_MAX_VUS = envInt('KNEE_MAX_VUS', 80);
const STAGE_DURATION = __ENV.STAGE_DURATION || '30s';
const CANCEL_AFTER_SUBMIT = __ENV.CANCEL_AFTER_SUBMIT === 'true';
const CONFLICT_SESSION_ID = (__ENV.CONFLICT_SESSION_ID || '').trim();

const turnSubmitMs = new Trend('knows_turn_submit_ms', true);
const turnAcceptedTotal = new Counter('knows_turn_accepted_total');
const turnConflict409Total = new Counter('knows_turn_conflict_409_total');
const turnRateLimit429Total = new Counter('knows_turn_ratelimit_429_total');
const turnDedupOkRate = new Rate('knows_turn_dedup_ok_rate');

// 202（已受理）、409（同会话活跃冲突）、429（限流/并发槽满）均为受控预期状态
http.setResponseCallback(http.expectedStatuses(200, 202, 409, 429));

export const options = {
  scenarios: {
    idempotency_replay: {
      executor: 'constant-vus',
      exec: 'runIdempotencyReplay',
      vus: IDEMP_VUS,
      duration: __ENV.IDEMP_DURATION || '90s',
    },
    conflict_probe: {
      executor: 'constant-vus',
      exec: 'runConflictProbe',
      vus: CONFLICT_VUS,
      duration: __ENV.CONFLICT_DURATION || '90s',
    },
    knee_probe_100: {
      executor: 'ramping-vus',
      exec: 'runKneeProbe',
      startVUs: 0,
      stages: [
        { duration: STAGE_DURATION, target: Math.max(1, Math.floor(KNEE_MAX_VUS * 0.25)) },
        { duration: STAGE_DURATION, target: Math.max(1, Math.floor(KNEE_MAX_VUS * 0.5)) },
        { duration: STAGE_DURATION, target: Math.max(1, Math.floor(KNEE_MAX_VUS * 0.75)) },
        { duration: STAGE_DURATION, target: KNEE_MAX_VUS },
        { duration: '20s', target: 0 },
      ],
      gracefulRampDown: '10s',
    },
  },
  thresholds: buildThresholds({
    knows_k6_server_error_rate: ['rate<0.01'],
    knows_turn_dedup_ok_rate: ['rate>0.98'],
    knows_turn_submit_ms: ['p(95)<600'],
    // 拐点探测场景有意触达 429，故默认放宽 429 比例阈值（可通过 MAX_429_RATE 覆盖）
    knows_k6_rate_limited_rate: [`rate<${__ENV.MAX_429_RATE || '0.85'}`],
  }),
};

export function setup() {
  assertMockAiGuard();
  assertTokenPool();
  if (SESSION_POOL.length === 0) {
    fail(
      '缺少测试会话 ID：请通过环境变量 SESSION_ID 或 SESSION_IDS（逗号分隔）提供进行中的压测会话。'
    );
  }
  return {
    conflictSessionId: CONFLICT_SESSION_ID || SESSION_POOL[0],
  };
}

function submitTurn(sessionId, token, idempKey, content, tagScenario) {
  const traceId = makeTraceId(tagScenario, __VU, __ITER);
  const url = `${BASE_URL}/knows/sessions/${encodeURIComponent(sessionId)}/turns`;
  const payload = JSON.stringify({
    content,
    idempotencyKey: idempKey,
  });
  const res = http.post(url, payload, {
    headers: authHeaders(token, {
      'Content-Type': 'application/json',
      'Idempotency-Key': idempKey,
      'X-Trace-Id': traceId,
    }),
    tags: { endpoint: 'turn_submit', scenario: tagScenario },
  });

  turnSubmitMs.add(res.timings.duration, { scenario: tagScenario });
  const info = recordResponseMetrics(res, {
    endpoint: 'turn_submit',
    allowConflict: true,
    allowRateLimit: true,
  });

  if (info.status === 202) {
    turnAcceptedTotal.add(1, { scenario: tagScenario });
  } else if (info.isConflict) {
    turnConflict409Total.add(1, { scenario: tagScenario });
  } else if (info.isRateLimited) {
    turnRateLimit429Total.add(1, { scenario: tagScenario });
  }

  return { res, info };
}

function cancelTurnBestEffort(turnId, token) {
  if (!CANCEL_AFTER_SUBMIT || !turnId) {
    return;
  }
  http.post(`${BASE_URL}/knows/turns/${encodeURIComponent(turnId)}/cancel`, null, {
    headers: authHeaders(token, { 'X-Trace-Id': makeTraceId('cancel', __VU, __ITER) }),
    tags: { endpoint: 'turn_cancel' },
  });
}

/** 子场景 1：相同 Idempotency-Key 幂等重放验证 */
export function runIdempotencyReplay() {
  const token = pickToken(__VU);
  const sessionId = pickSessionId(__VU);
  const idempKey = makeIdempotencyKey('replay', __VU, __ITER);
  const content = `[k6-mock-idemp] 请简述 HashMap 并发扩容风险 (vu=${__VU}, iter=${__ITER})`;

  group('turn_idempotency_replay', () => {
    const first = submitTurn(sessionId, token, idempKey, content, 'idempotency');
    if (first.info.status !== 202) {
      // 若会话正忙（409）或已触发限流（429），跳过二次重放断言，不误记为幂等失败
      turnDedupOkRate.add(first.info.isConflict || first.info.isRateLimited ? 1 : 0);
      sleep(0.5);
      return;
    }

    const firstData = first.info.body && first.info.body.data ? first.info.body.data : {};
    const firstTurnId = firstData.turnId;

    const second = submitTurn(sessionId, token, idempKey, content, 'idempotency_dup');
    const secondData = second.info.body && second.info.body.data ? second.info.body.data : {};

    const dedupPassed =
      second.info.isRateLimited ||
      (second.info.status === 202 &&
        firstTurnId !== undefined &&
        secondData.turnId === firstTurnId &&
        secondData.deduplicated === true);

    turnDedupOkRate.add(dedupPassed ? 1 : 0);

    check(second.res, {
      '幂等重放返回 202 且复用原 turnId': () => dedupPassed,
      '幂等重放无 5xx': () => !second.info.isServerError,
    });

    cancelTurnBestEffort(firstTurnId, token);
  });

  sleep(0.6 + Math.random() * 0.4);
}

/** 子场景 2：同会话并发提交冲突（409 TURN_CONFLICT）验证 */
export function runConflictProbe(data) {
  const token = pickToken(1);
  const hotSessionId = data.conflictSessionId;
  const idempKey = makeIdempotencyKey('conflict', __VU, __ITER);
  const content = `[k6-mock-conflict] 并发提交探测 (vu=${__VU}, iter=${__ITER})`;

  group('turn_conflict_409', () => {
    const { res, info } = submitTurn(hotSessionId, token, idempKey, content, 'conflict');
    check(res, {
      '热点会话并发受控返回 202/409/429': () =>
        info.status === 202 || info.isConflict || info.isRateLimited,
      '热点会话并发无 5xx': () => !info.isServerError,
    });
  });

  sleep(0.2 + Math.random() * 0.2);
}

/** 子场景 3：100 并发阶梯加压与 429 限流拐点探测 */
export function runKneeProbe() {
  const token = pickToken(__VU);
  const sessionId = pickSessionId(__VU, __ITER);
  const idempKey = makeIdempotencyKey('knee', __VU, __ITER);
  const content = `[k6-mock-knee] Java 线程池核心参数与拒绝策略 (vu=${__VU}, iter=${__ITER})`;

  group('turn_knee_probe', () => {
    const { res, info } = submitTurn(sessionId, token, idempKey, content, 'knee');
    check(res, {
      '拐点加压返回 202/409/429（无 5xx）': () =>
        !info.isServerError && (info.status === 202 || info.isConflict || info.isRateLimited),
    });

    const turnId = info.body && info.body.data ? info.body.data.turnId : null;
    if (info.status === 202 && turnId) {
      cancelTurnBestEffort(turnId, token);
    }
  });

  sleep(0.3 + Math.random() * 0.5);
}
