import http from 'k6/http';
import { check, group, sleep } from 'k6';
import { Trend } from 'k6/metrics';
import {
  ACTUATOR_URL,
  BASE_URL,
  SESSION_POOL,
  assertTokenPool,
  authHeaders,
  buildThresholds,
  envInt,
  makeTraceId,
  pickSessionId,
  pickToken,
  recordResponseMetrics,
} from './common.js';

/**
 * 场景 1：1000 在线混合读/列表/健康/历史压测（零模型额度消耗）
 *
 * 流量配比：
 * - 10% 健康探针（Actuator readiness，若 ACTUATOR_URL 为空则改走 /knows/career/available）
 * - 25% 可选职业列表 GET /knows/career/available
 * - 25% 历史会话分页 GET /knows/session/list?pageNum=1&pageSize=10
 * - 25% 知识库分页   GET /knows/knowledge/list?pageNum=1&pageSize=10
 * - 15% 会话聊天历史 GET /knows/chat/history/{sessionId}（无预置 SESSION_IDS 时改走文档状态分页）
 *
 * 示例：
 *   k6 run -e BASE_URL=http://127.0.0.1:8080 -e ACTUATOR_URL=http://127.0.0.1:9090 \
 *     -e TOKENS="<jwt1>,<jwt2>" -e SESSION_IDS="<sid1>,<sid2>" \
 *     loadtest/k6/scenario-online-1000.js
 */

const TARGET_VUS = envInt('TARGET_VUS', 1000);
const RAMP_UP = __ENV.RAMP_UP || '60s';
const HOLD_DURATION = __ENV.HOLD_DURATION || '3m';
const RAMP_DOWN = __ENV.RAMP_DOWN || '30s';
const P95_READ_MS = envInt('P95_READ_MS', 500);
const P99_READ_MS = envInt('P99_READ_MS', 1200);
const P95_HISTORY_MS = envInt('P95_HISTORY_MS', 800);

const healthDuration = new Trend('knows_online_health_ms', true);
const listDuration = new Trend('knows_online_list_ms', true);
const historyDuration = new Trend('knows_online_history_ms', true);

// 将 200 与 429 视为 k6 传输层可观察状态，由 knows_k6_rate_limited_rate 与 knows_k6_server_error_rate 分别卡阈值
http.setResponseCallback(http.expectedStatuses(200, 429));

export const options = {
  scenarios: {
    online_1000_mixed: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: RAMP_UP, target: Math.max(1, Math.floor(TARGET_VUS * 0.3)) },
        { duration: RAMP_UP, target: TARGET_VUS },
        { duration: HOLD_DURATION, target: TARGET_VUS },
        { duration: RAMP_DOWN, target: 0 },
      ],
      gracefulRampDown: '15s',
    },
  },
  thresholds: buildThresholds({
    http_req_failed: ['rate<0.01'],
    knows_k6_biz_error_rate: ['rate<0.01'],
    knows_online_health_ms: ['p(95)<200'],
    knows_online_list_ms: [`p(95)<${P95_READ_MS}`, `p(99)<${P99_READ_MS}`],
    knows_online_history_ms: [`p(95)<${P95_HISTORY_MS}`],
  }),
};

export function setup() {
  assertTokenPool();
  return {
    hasActuator: Boolean(ACTUATOR_URL),
    hasSessions: SESSION_POOL.length > 0,
  };
}

export default function (data) {
  const token = pickToken(__VU);
  const traceId = makeTraceId('online', __VU, __ITER);
  const headers = authHeaders(token, { 'X-Trace-Id': traceId });
  const roll = Math.random();

  if (roll < 0.10) {
    group('health_probe', () => {
      const url = data.hasActuator
        ? `${ACTUATOR_URL}/actuator/health/readiness`
        : `${BASE_URL}/knows/career/available`;
      const params = data.hasActuator
        ? { headers: { Accept: 'application/json', 'X-Trace-Id': traceId }, tags: { endpoint: 'health' } }
        : { headers, tags: { endpoint: 'career_available' } };
      const res = http.get(url, params);
      healthDuration.add(res.timings.duration);
      const info = recordResponseMetrics(res, { endpoint: 'health' });
      check(res, {
        '健康探针状态 200/429': () => info.status === 200 || info.isRateLimited,
        '健康探针无 5xx': () => !info.isServerError,
      });
    });
  } else if (roll < 0.35) {
    group('career_available', () => {
      const res = http.get(`${BASE_URL}/knows/career/available`, {
        headers,
        tags: { endpoint: 'career_available' },
      });
      listDuration.add(res.timings.duration);
      const info = recordResponseMetrics(res, { endpoint: 'career_available' });
      check(res, {
        '职业列表业务成功或受控限流': () => info.isBizOk || info.isRateLimited,
      });
    });
  } else if (roll < 0.60) {
    group('session_list', () => {
      const pageNum = (__ITER % 3) + 1;
      const res = http.get(`${BASE_URL}/knows/session/list?pageNum=${pageNum}&pageSize=10`, {
        headers,
        tags: { endpoint: 'session_list' },
      });
      listDuration.add(res.timings.duration);
      const info = recordResponseMetrics(res, { endpoint: 'session_list' });
      check(res, {
        '会话列表业务成功或受控限流': () => info.isBizOk || info.isRateLimited,
      });
    });
  } else if (roll < 0.85) {
    group('knowledge_list', () => {
      const pageNum = (__ITER % 3) + 1;
      const res = http.get(`${BASE_URL}/knows/knowledge/list?pageNum=${pageNum}&pageSize=10`, {
        headers,
        tags: { endpoint: 'knowledge_list' },
      });
      listDuration.add(res.timings.duration);
      const info = recordResponseMetrics(res, { endpoint: 'knowledge_list' });
      check(res, {
        '知识库列表业务成功或受控限流': () => info.isBizOk || info.isRateLimited,
      });
    });
  } else {
    group('chat_history_or_docs', () => {
      if (data.hasSessions) {
        const sessionId = pickSessionId(__VU, __ITER);
        const res = http.get(`${BASE_URL}/knows/chat/history/${encodeURIComponent(sessionId)}`, {
          headers,
          tags: { endpoint: 'chat_history' },
        });
        historyDuration.add(res.timings.duration);
        const info = recordResponseMetrics(res, { endpoint: 'chat_history' });
        check(res, {
          '会话历史业务成功或受控限流': () => info.isBizOk || info.isRateLimited,
        });
      } else {
        const res = http.get(`${BASE_URL}/knows/knowledge/documents?pageNum=1&pageSize=10`, {
          headers,
          tags: { endpoint: 'knowledge_documents' },
        });
        historyDuration.add(res.timings.duration);
        const info = recordResponseMetrics(res, { endpoint: 'knowledge_documents' });
        check(res, {
          '文档入库状态分页业务成功或受控限流': () => info.isBizOk || info.isRateLimited,
        });
      }
    });
  }

  // 模拟真实在线用户的阅读停顿（0.5s ~ 1.5s）
  sleep(0.5 + Math.random());
}
