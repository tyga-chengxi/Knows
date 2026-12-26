import http from 'k6/http';
import { check, fail, group, sleep } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';
import {
  BASE_URL,
  TURN_POOL,
  assertTokenPool,
  authHeaders,
  buildThresholds,
  envInt,
  makeTraceId,
  pickToken,
  pickTurnId,
  recordResponseMetrics,
} from './common.js';

/**
 * 场景 2：300 并发回合事件订阅（SSE + 小程序增量轮询）与断线续传压测
 *
 * 零模型额度消耗：默认针对预置的 TURN_ID / TURN_IDS（已落库回合事件，支持从任意 seq 回放续传）执行压测。
 * 并发拆分（默认合计 300 并发，可通过 SSE_VUS / POLL_VUS 调整）：
 * - sse_reconnect_resume（默认 200 VUs）：调用 GET /knows/turns/{turnId}/events?mode=sse
 *   模拟首次订阅 -> 客户端断连 -> 携带 Last-Event-ID 与 afterSeq 续传，验证单机 300 连接上限与断线续传无 5xx。
 * - poll_incremental_resume（默认 100 VUs）：调用 GET /knows/turns/{turnId} 快照对齐 +
 *   GET /knows/turns/{turnId}/events?mode=poll&afterSeq=N&limit=50 增量翻页，验证 seq 单调递增与无回退。
 *
 * 示例：
 *   k6 run -e BASE_URL=http://127.0.0.1:8080 -e TOKENS="<jwt1>,<jwt2>" \
 *     -e TURN_IDS="1001,1002,1003" loadtest/k6/scenario-sse-300.js
 */

const SSE_VUS = envInt('SSE_VUS', 200);
const POLL_VUS = envInt('POLL_VUS', 100);
const RAMP_UP = __ENV.RAMP_UP || '30s';
const HOLD_DURATION = __ENV.HOLD_DURATION || '2m';
const RAMP_DOWN = __ENV.RAMP_DOWN || '20s';
const SSE_READ_TIMEOUT = __ENV.SSE_READ_TIMEOUT || '8s';
const RESUME_ROUNDS = envInt('RESUME_ROUNDS', 3);

const sseConnectTrend = new Trend('knows_sse_connect_ms', true);
const sseResumeSuccessRate = new Rate('knows_sse_resume_success_rate');
const sseEventsParsedCounter = new Counter('knows_sse_events_parsed_total');
const pollDurationTrend = new Trend('knows_poll_duration_ms', true);
const pollMonotonicSeqRate = new Rate('knows_poll_monotonic_seq_rate');

http.setResponseCallback(http.expectedStatuses(200, 429));

export const options = {
  scenarios: {
    sse_reconnect_resume: {
      executor: 'ramping-vus',
      exec: 'runSseReconnect',
      startVUs: 0,
      stages: [
        { duration: RAMP_UP, target: SSE_VUS },
        { duration: HOLD_DURATION, target: SSE_VUS },
        { duration: RAMP_DOWN, target: 0 },
      ],
      gracefulRampDown: '10s',
    },
    poll_incremental_resume: {
      executor: 'ramping-vus',
      exec: 'runPollResume',
      startVUs: 0,
      stages: [
        { duration: RAMP_UP, target: POLL_VUS },
        { duration: HOLD_DURATION, target: POLL_VUS },
        { duration: RAMP_DOWN, target: 0 },
      ],
      gracefulRampDown: '10s',
    },
  },
  thresholds: buildThresholds({
    knows_k6_server_error_rate: ['rate<0.005'],
    knows_sse_resume_success_rate: ['rate>0.95'],
    knows_poll_monotonic_seq_rate: ['rate>0.99'],
    knows_poll_duration_ms: ['p(95)<400'],
  }),
};

export function setup() {
  assertTokenPool();
  if (TURN_POOL.length === 0) {
    fail(
      '缺少预置回合 ID：请通过环境变量 TURN_ID 或 TURN_IDS（逗号分隔）指定测试账号名下已生成的回合 ID，避免触发真实 AI 调用。'
    );
  }
  return {
    turnCount: TURN_POOL.length,
  };
}

/** 从标准 SSE 响应文本中解析最大事件序号 id: <seq> 与事件数量 */
function parseSseBody(body) {
  if (!body || typeof body !== 'string') {
    return { eventCount: 0, maxSeq: 0, hasTerminal: false };
  }
  let eventCount = 0;
  let maxSeq = 0;
  let hasTerminal = false;
  const lines = body.split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    const line = lines[i];
    if (line.startsWith('id:')) {
      const seq = parseInt(line.slice(3).trim(), 10);
      if (Number.isFinite(seq) && seq > maxSeq) {
        maxSeq = seq;
      }
    } else if (line.startsWith('event:')) {
      eventCount++;
      const ev = line.slice(6).trim();
      if (ev === 'done' || ev === 'error') {
        hasTerminal = true;
      }
    }
  }
  return { eventCount, maxSeq, hasTerminal };
}

/** 子场景 A：Web SSE 订阅与 Last-Event-ID / afterSeq 断线续传 */
export function runSseReconnect() {
  const token = pickToken(__VU);
  const turnId = pickTurnId(__VU, __ITER);

  group('sse_connect_and_resume', () => {
    let cursorSeq = 0;
    for (let round = 0; round < RESUME_ROUNDS; round++) {
      const traceId = makeTraceId('sse', __VU, __ITER * 10 + round);
      const extraHeaders = {
        Accept: 'text/event-stream',
        'Cache-Control': 'no-cache',
        'X-Trace-Id': traceId,
      };
      // 模拟浏览器 EventSource 断线重连：第 2 轮起同时验证 Last-Event-ID 与 afterSeq
      let url = `${BASE_URL}/knows/turns/${encodeURIComponent(turnId)}/events?mode=sse`;
      if (round === 1 && cursorSeq > 0) {
        extraHeaders['Last-Event-ID'] = String(cursorSeq);
      } else if (round >= 2) {
        url += `&afterSeq=${cursorSeq}`;
      }

      const res = http.get(url, {
        headers: authHeaders(token, extraHeaders),
        timeout: SSE_READ_TIMEOUT,
        tags: { endpoint: 'turn_events_sse', round: String(round) },
      });

      const isActiveTimeout = res.status === 0 && res.error_code === 1050;
      if (!isActiveTimeout) {
        sseConnectTrend.add(res.timings.duration);
        const info = recordResponseMetrics(res, { endpoint: 'turn_events_sse' });
        const parsed = parseSseBody(res.body);
        if (parsed.eventCount > 0) {
          sseEventsParsedCounter.add(parsed.eventCount);
        }

        const ok = info.status === 200 || info.isRateLimited;
        sseResumeSuccessRate.add(ok ? 1 : 0);

        check(res, {
          'SSE 订阅返回 200 或受控 429': () => ok,
          'SSE 续传序号无倒退': () => info.isRateLimited || parsed.maxSeq === 0 || parsed.maxSeq >= cursorSeq,
        });

        if (parsed.maxSeq > cursorSeq) {
          cursorSeq = parsed.maxSeq;
        }
        // 已读到终态且已完成至少一次续传验证时提前结束本轮
        if (parsed.hasTerminal && round >= 1) {
          break;
        }
      } else {
        // 活跃长流在设定窗口内主动断开属于预期断连演练，不计入 5xx
        sseResumeSuccessRate.add(1);
      }

      sleep(0.2 + Math.random() * 0.3);
    }
  });

  sleep(0.5 + Math.random() * 0.5);
}

/** 子场景 B：小程序增量轮询（mode=poll）与快照对齐 */
export function runPollResume() {
  const token = pickToken(__VU);
  const turnId = pickTurnId(__VU, __ITER);

  group('poll_snapshot_and_incremental', () => {
    const traceId = makeTraceId('poll', __VU, __ITER);
    const snapRes = http.get(`${BASE_URL}/knows/turns/${encodeURIComponent(turnId)}`, {
      headers: authHeaders(token, { 'X-Trace-Id': traceId }),
      tags: { endpoint: 'turn_snapshot' },
    });
    pollDurationTrend.add(snapRes.timings.duration);
    const snapInfo = recordResponseMetrics(snapRes, { endpoint: 'turn_snapshot' });
    check(snapRes, {
      '回合快照返回 200 或受控 429': () => snapInfo.isBizOk || snapInfo.isRateLimited,
    });

    let afterSeq = 0;
    for (let step = 0; step < RESUME_ROUNDS; step++) {
      const pollTrace = makeTraceId('poll-inc', __VU, __ITER * 10 + step);
      const url = `${BASE_URL}/knows/turns/${encodeURIComponent(turnId)}/events?mode=poll&afterSeq=${afterSeq}&limit=20`;
      const res = http.get(url, {
        headers: authHeaders(token, { 'X-Trace-Id': pollTrace, 'X-Client-Type': 'mini_program' }),
        tags: { endpoint: 'turn_events_poll' },
      });
      pollDurationTrend.add(res.timings.duration);
      const info = recordResponseMetrics(res, { endpoint: 'turn_events_poll' });

      if (info.isRateLimited) {
        pollMonotonicSeqRate.add(1);
        break;
      }

      const payload = info.body && info.body.data ? info.body.data : null;
      const lastSeq = payload && typeof payload.lastSeq === 'number' ? payload.lastSeq : afterSeq;
      const monotonic = info.isBizOk && lastSeq >= afterSeq;
      pollMonotonicSeqRate.add(monotonic ? 1 : 0);

      check(res, {
        '增量轮询返回成功': () => info.isBizOk,
        '增量轮询 lastSeq 单调不减': () => lastSeq >= afterSeq,
      });

      if (!payload || payload.completed || lastSeq === afterSeq) {
        break;
      }
      afterSeq = lastSeq;
      const nextDelayMs = typeof payload.nextPollDelayMs === 'number' ? payload.nextPollDelayMs : 300;
      sleep(Math.min(Math.max(nextDelayMs, 100), 1500) / 1000);
    }
  });

  sleep(0.5 + Math.random() * 0.5);
}
