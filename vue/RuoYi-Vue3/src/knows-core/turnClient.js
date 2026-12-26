import { API_ENDPOINTS, buildApiPath } from '@knows/contracts/api-paths'
import { ERROR_CODES } from '@knows/contracts/errors'
import { TURN_EVENT_TYPES, isTerminalTurnEvent } from '@knows/contracts/events'
import {
  ContractViolationError,
  validateTurnSubmitResult,
  validateTurnEventEnvelope,
  validateTurnEventsResponse,
} from '@knows/contracts/validators'
import { getAuthHeaders, singleFlightRefresh, clearSession } from './authSession'
import { normalizeKnowsError } from './errorMapper'
import { knowsRequest, generateIdempotencyKey, unwrapEnvelope } from './httpClient'

const NON_REFRESHABLE_CODES = new Set([ERROR_CODES.AUTH_SESSION_REVOKED, ERROR_CODES.AUTH_REFRESH_REPLAY])
const getDefaultBaseUrl = () => import.meta.env?.VITE_APP_BASE_API || '/dev-api'

function createAbortError() {
  const err = new Error('请求已取消')
  err.name = 'AbortError'
  err.code = 'ABORT_ERR'
  return err
}

function sleepAbortable(ms, signal) {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) { reject(createAbortError()); return }
    const onAbort = () => { clearTimeout(timer); signal?.removeEventListener('abort', onAbort); reject(createAbortError()) }
    const timer = setTimeout(() => { signal?.removeEventListener('abort', onAbort); resolve() }, ms)
    signal?.addEventListener('abort', onAbort, { once: true })
  })
}

/** 解析单个 SSE 帧块（event:/id:/data:），并经契约 shape guard 校验 */
export function parseSseFrame(rawBlock, turnId, fallbackSeq = 0) {
  let eventName = ''
  let id = ''
  const dataLines = []
  for (const line of rawBlock.split(/\r?\n/)) {
    if (!line || line.startsWith(':')) continue
    if (line.startsWith('event:')) eventName = line.slice(6).trim()
    else if (line.startsWith('id:')) id = line.slice(3).trim()
    else if (line.startsWith('data:')) dataLines.push(line.slice(5).trimStart())
  }
  const rawData = dataLines.join('\n').trim()
  if (!rawData) return null

  let parsed
  try {
    parsed = JSON.parse(rawData)
  } catch (err) {
    throw new ContractViolationError('TurnEventEnvelope', `invalid JSON frame: ${err.message}`, rawData)
  }

  // 兼容 TurnService 15s 具名 heartbeat 帧（data 为 { serverTime, lastSeq }）
  if (eventName === TURN_EVENT_TYPES.HEARTBEAT && parsed && typeof parsed === 'object' && !parsed.type) {
    const hbSeq = Number(parsed.lastSeq ?? fallbackSeq) || 0
    return validateTurnEventEnvelope({
      turnId: Number(turnId),
      seq: hbSeq,
      schemaVersion: 1,
      type: TURN_EVENT_TYPES.HEARTBEAT,
      payload: { serverTimeMs: Number(parsed.serverTime ?? parsed.serverTimeMs) || Date.now(), lastSeq: hbSeq },
      timestampMs: Date.now(),
    })
  }

  if (parsed && typeof parsed === 'object') {
    if (!parsed.type && eventName) parsed = { ...parsed, type: eventName }
    if (parsed.seq === undefined && /^\d+$/.test(id)) parsed = { ...parsed, seq: Number(id) }
  }
  return validateTurnEventEnvelope(parsed)
}

/** 提交新对话回合（POST /knows/sessions/{sessionId}/turns） */
export async function submitTurn(sessionId, content, options = {}) {
  const idempotencyKey = options.idempotencyKey || generateIdempotencyKey('turn')
  const body = { content, idempotencyKey }
  if (options.retryOfTurnId !== undefined && options.retryOfTurnId !== null) body.retryOfTurnId = options.retryOfTurnId
  const result = await knowsRequest({
    url: buildApiPath(API_ENDPOINTS.submitChatTurn.path, { sessionId }),
    method: API_ENDPOINTS.submitChatTurn.method,
    body,
    idempotencyKey,
    signal: options.signal,
    timeoutMs: options.timeoutMs ?? 15000,
    validator: validateTurnSubmitResult,
    baseURL: options.baseURL,
    fetchImpl: options.fetchImpl,
  })
  return { ...result, idempotencyKey }
}

/** 显式协作取消回合（POST /knows/turns/{turnId}/cancel） */
export function cancelTurn(turnId, options = {}) {
  return knowsRequest({
    url: buildApiPath(API_ENDPOINTS.cancelChatTurn.path, { turnId }),
    method: API_ENDPOINTS.cancelChatTurn.method,
    idempotent: false,
    signal: options.signal,
    timeoutMs: options.timeoutMs ?? 10000,
    validator: validateTurnEventsResponse,
    baseURL: options.baseURL,
    fetchImpl: options.fetchImpl,
  })
}

/** 查询回合当前快照（GET /knows/turns/{turnId}） */
export function getTurnSnapshot(turnId, options = {}) {
  return knowsRequest({
    url: buildApiPath(API_ENDPOINTS.getChatTurnSnapshot.path, { turnId }),
    method: API_ENDPOINTS.getChatTurnSnapshot.method,
    signal: options.signal,
    timeoutMs: options.timeoutMs ?? 10000,
    validator: validateTurnEventsResponse,
    baseURL: options.baseURL,
    fetchImpl: options.fetchImpl,
  })
}

/**
 * 订阅可续传 SSE 回合事件流：afterSeq + Last-Event-ID + 15s heartbeat 监测 + 指数退避重连 + (turnId,seq) 去重
 */
export async function subscribeTurnEvents(turnId, options = {}) {
  const {
    afterSeq = 0, onEvent, onReconnect, onHeartbeat, onError, onOpen,
    signal: externalSignal, heartbeatTimeoutMs = 35000, maxReconnectAttempts = 5,
    baseBackoffMs = 500, maxBackoffMs = 10000, baseURL = getDefaultBaseUrl(),
    fetchImpl = globalThis.fetch,
  } = options

  const numericTurnId = Number(turnId)
  let lastSeq = Math.max(0, Number(afterSeq) || 0)
  const seenKeys = new Set()
  let attempt = 0
  let authRefreshed = false
  let terminated = false

  const emitFatal = (err) => {
    const mapped = normalizeKnowsError(err)
    onError?.(mapped)
    throw mapped
  }

  while (!terminated) {
    if (externalSignal?.aborted) return { terminated: false, aborted: true, lastSeq }

    const streamController = new AbortController()
    let heartbeatTimer = null
    let heartbeatTimedOut = false
    const onExternalAbort = () => streamController.abort()
    externalSignal?.addEventListener('abort', onExternalAbort, { once: true })

    const resetWatchdog = () => {
      if (heartbeatTimer) clearTimeout(heartbeatTimer)
      if (heartbeatTimeoutMs > 0) {
        heartbeatTimer = setTimeout(() => { heartbeatTimedOut = true; streamController.abort() }, heartbeatTimeoutMs)
      }
    }
    const cleanupAttempt = () => {
      if (heartbeatTimer) { clearTimeout(heartbeatTimer); heartbeatTimer = null }
      externalSignal?.removeEventListener('abort', onExternalAbort)
    }

    try {
      const path = buildApiPath(API_ENDPOINTS.streamOrPollTurnEvents.path, { turnId: numericTurnId })
      const headers = { Accept: 'text/event-stream', 'X-Knows-Envelope': 'v2', ...getAuthHeaders({ includeClientType: true }) }
      if (lastSeq > 0) headers['Last-Event-ID'] = String(lastSeq)

      resetWatchdog()
      const response = await fetchImpl(`${String(baseURL).replace(/\/+$/, '')}${path}?afterSeq=${lastSeq}`, {
        method: API_ENDPOINTS.streamOrPollTurnEvents.method,
        headers,
        credentials: 'include',
        signal: streamController.signal,
      })

      if (response.status === 401) {
        const raw = await response.json().catch(() => null)
        const mapped = normalizeKnowsError(raw || { status: 401 }, { httpStatus: 401 })
        if (NON_REFRESHABLE_CODES.has(mapped.code) || authRefreshed) {
          if (NON_REFRESHABLE_CODES.has(mapped.code)) clearSession({ broadcast: true, reason: mapped.code })
          emitFatal(mapped)
        }
        authRefreshed = true
        await singleFlightRefresh()
        continue
      }

      const ct = (response.headers?.get?.('content-type') || '').toLowerCase()
      if (!response.ok || ct.includes('application/json')) {
        const raw = await response.json().catch(() => null)
        try { unwrapEnvelope(raw, response.status || 500) } catch (err) { emitFatal(err) }
        emitFatal(normalizeKnowsError({ message: '流式响应格式异常' }, { httpStatus: response.status || 500 }))
      }
      if (!response.body || typeof response.body.getReader !== 'function') {
        emitFatal(normalizeKnowsError({ message: '响应流不可用' }, { httpStatus: 500 }))
      }

      onOpen?.({ turnId: numericTurnId, afterSeq: lastSeq, attempt })
      attempt = 0

      const reader = response.body.getReader()
      const decoder = new TextDecoder()
      let buffer = ''

      const processBlock = (block) => {
        if (!block.trim()) return
        const envelope = parseSseFrame(block, numericTurnId, lastSeq)
        if (!envelope) return
        resetWatchdog()
        if (envelope.type === TURN_EVENT_TYPES.HEARTBEAT) { onHeartbeat?.(envelope); return }

        const dedupeKey = `${envelope.turnId}:${envelope.seq}`
        if (seenKeys.has(dedupeKey) || (envelope.seq > 0 && envelope.seq <= lastSeq)) return
        seenKeys.add(dedupeKey)
        if (envelope.seq > lastSeq) lastSeq = envelope.seq

        onEvent?.(envelope)
        if (envelope.type === TURN_EVENT_TYPES.ERROR) {
          terminated = true
          onError?.(normalizeKnowsError({ code: envelope.payload?.code, message: envelope.payload?.message, traceId: envelope.payload?.traceId }))
          return
        }
        if (isTerminalTurnEvent(envelope.type)) terminated = true
      }

      while (!terminated) {
        const { done, value } = await reader.read()
        if (done) break
        resetWatchdog()
        buffer += decoder.decode(value, { stream: true })
        const parts = buffer.split(/\r?\n\r?\n/)
        buffer = parts.pop() || ''
        for (const part of parts) { processBlock(part); if (terminated) break }
      }
      if (!terminated) {
        buffer += decoder.decode()
        for (const part of buffer.split(/\r?\n\r?\n/)) { processBlock(part); if (terminated) break }
      }
      if (terminated) return { terminated: true, aborted: false, lastSeq }
      throw new Error('SSE_PREMATURE_EOF')
    } catch (err) {
      if (externalSignal?.aborted) return { terminated: false, aborted: true, lastSeq }
      if (err?.isKnowsError) throw err
      if (err?.name === 'ContractViolationError') emitFatal(err)

      attempt += 1
      if (attempt > maxReconnectAttempts) {
        emitFatal(normalizeKnowsError({
          code: ERROR_CODES.AI_MID_STREAM_FAILED,
          message: heartbeatTimedOut ? '心跳超时且重连失败' : (err?.message || '连接中断且重连失败'),
        }))
      }
      const delayMs = Math.min(maxBackoffMs, baseBackoffMs * (2 ** (attempt - 1)))
      onReconnect?.({ attempt, afterSeq: lastSeq, delayMs, reason: heartbeatTimedOut ? 'heartbeat_timeout' : (err?.message || 'network_error') })
      await sleepAbortable(delayMs, externalSignal)
    } finally {
      cleanupAttempt()
    }
  }
  return { terminated: true, aborted: false, lastSeq }
}
