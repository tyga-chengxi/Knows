import { ERROR_CODES } from '@knows/contracts/errors'
import { validateErrorEnvelope } from '@knows/contracts/validators'
import { getAuthHeaders, singleFlightRefresh, clearSession } from './authSession'
import { normalizeKnowsError } from './errorMapper'

const WRITE_METHODS = new Set(['POST', 'PUT', 'PATCH', 'DELETE'])
const NO_REFRESH_PATHS = ['/knows/auth/refresh', '/knows/auth/logout', '/knows/auth/login/', '/knows/auth/wx/login']
const NON_REFRESHABLE_CODES = new Set([ERROR_CODES.AUTH_SESSION_REVOKED, ERROR_CODES.AUTH_REFRESH_REPLAY])

const getDefaultBaseUrl = () => import.meta.env?.VITE_APP_BASE_API || '/dev-api'

/** 生成写请求幂等键（≤ 64 字符） */
export function generateIdempotencyKey(prefix = 'k') {
  const rand = typeof globalThis.crypto?.randomUUID === 'function'
    ? globalThis.crypto.randomUUID().replace(/-/g, '')
    : `${Date.now().toString(36)}${Math.random().toString(36).slice(2, 14)}`
  return `${prefix}-${rand}`.slice(0, 64)
}

export function isAuthNoRetryUrl(url = '') {
  return NO_REFRESH_PATHS.some((p) => String(url).includes(p))
}

export function isContractErrorEnvelope(payload) {
  return Boolean(payload && typeof payload === 'object' && !Array.isArray(payload) && typeof payload.code === 'string' && payload.code.trim())
}

/** 双读解包：兼容 RuoYi AjaxResult（数字 code）与 M3 契约信封（字符串 code / 直出对象） */
export function unwrapEnvelope(payload, httpStatus = 200) {
  if (payload === null || payload === undefined) {
    if (httpStatus >= 400) throw normalizeKnowsError({ status: httpStatus }, { httpStatus })
    return null
  }
  if (typeof payload !== 'object' || Array.isArray(payload)) return payload
  if (isContractErrorEnvelope(payload)) {
    throw normalizeKnowsError(validateErrorEnvelope(payload), { httpStatus })
  }
  if (typeof payload.code === 'number') {
    if (payload.code === 200) return payload.data !== undefined ? payload.data : payload
    throw normalizeKnowsError(payload, { httpStatus: payload.code >= 400 ? payload.code : httpStatus })
  }
  if (httpStatus >= 400) throw normalizeKnowsError(payload, { httpStatus })
  return payload
}

function buildUrl(baseURL, path, query) {
  const base = String(baseURL || '').replace(/\/+$/, '')
  const rel = String(path || '').startsWith('/') ? path : `/${path}`
  let fullUrl = `${base}${rel}`
  if (query && typeof query === 'object') {
    const params = new URLSearchParams()
    for (const [k, v] of Object.entries(query)) {
      if (v !== undefined && v !== null && v !== '') params.append(k, String(v))
    }
    const qs = params.toString()
    if (qs) fullUrl += (fullUrl.includes('?') ? '&' : '?') + qs
  }
  return fullUrl
}

function createTimedController(externalSignal, timeoutMs) {
  const controller = new AbortController()
  let timer = null
  let timedOut = false
  const onAbort = () => controller.abort()
  if (externalSignal) {
    if (externalSignal.aborted) controller.abort()
    else externalSignal.addEventListener('abort', onAbort, { once: true })
  }
  if (Number(timeoutMs) > 0) {
    timer = setTimeout(() => { timedOut = true; controller.abort() }, Number(timeoutMs))
  }
  return {
    signal: controller.signal,
    isTimedOut: () => timedOut,
    cleanup: () => {
      if (timer) { clearTimeout(timer); timer = null }
      if (externalSignal) externalSignal.removeEventListener('abort', onAbort)
    },
  }
}

/**
 * Knows 统一 HTTP 客户端：双读信封、写请求 Idempotency-Key、AbortController 超时取消、
 * 401 单飞刷新重放（保留幂等键）与 @knows/contracts/validators 运行时 shape guard
 */
export async function knowsRequest(options = {}) {
  const {
    url, method = 'GET', query, body, headers: extraHeaders = {},
    idempotencyKey: providedKey, idempotent = true, includeCsrf = false,
    credentials = 'include', timeoutMs = 15000, signal: externalSignal,
    validator, retryOn401 = true, baseURL = getDefaultBaseUrl(),
    fetchImpl = globalThis.fetch, _retried = false,
  } = options

  const upperMethod = String(method).toUpperCase()
  const isWrite = WRITE_METHODS.has(upperMethod)
  const effectiveKey = isWrite && idempotent ? (providedKey || generateIdempotencyKey()) : providedKey

  const reqHeaders = {
    'X-Knows-Envelope': 'v2',
    ...getAuthHeaders({ includeCsrf: includeCsrf || isWrite, includeClientType: true }),
    ...extraHeaders,
  }
  if (body !== undefined && !(body instanceof FormData) && !reqHeaders['Content-Type']) {
    reqHeaders['Content-Type'] = 'application/json'
  }
  if (effectiveKey && !reqHeaders['Idempotency-Key']) {
    reqHeaders['Idempotency-Key'] = effectiveKey
  }

  const { signal, isTimedOut, cleanup } = createTimedController(externalSignal, timeoutMs)
  try {
    const response = await fetchImpl(buildUrl(baseURL, url, query), {
      method: upperMethod,
      headers: reqHeaders,
      credentials,
      signal,
      body: body === undefined ? undefined : (body instanceof FormData || typeof body === 'string' ? body : JSON.stringify(body)),
    })

    const ct = (response.headers?.get?.('content-type') || '').toLowerCase()
    let raw = null
    if (ct.includes('application/json')) {
      raw = await response.json().catch(() => null)
    } else {
      const text = await response.text().catch(() => '')
      if (text) { try { raw = JSON.parse(text) } catch { raw = text } }
    }

    try {
      const data = unwrapEnvelope(raw, response.status)
      return typeof validator === 'function' ? validator(data) : data
    } catch (err) {
      const mapped = normalizeKnowsError(err, { httpStatus: response.status })
      const is401 = response.status === 401 || mapped.httpStatus === 401 || mapped.code === ERROR_CODES.AUTH_TOKEN_EXPIRED
      if (is401 && NON_REFRESHABLE_CODES.has(mapped.code)) {
        clearSession({ broadcast: true, reason: mapped.code })
        throw mapped
      }
      if (is401 && retryOn401 && !_retried && !isAuthNoRetryUrl(url)) {
        await singleFlightRefresh()
        return knowsRequest({ ...options, idempotencyKey: effectiveKey, _retried: true })
      }
      throw mapped
    }
  } catch (err) {
    if (err?.isKnowsError || err?.name === 'ContractViolationError') throw err
    if (isTimedOut()) throw normalizeKnowsError({ name: 'TimeoutError', message: '请求超时' }, { httpStatus: 504 })
    if (externalSignal?.aborted || err?.name === 'AbortError') {
      const abortErr = new Error('请求已取消')
      abortErr.name = 'AbortError'
      abortErr.code = 'ABORT_ERR'
      throw abortErr
    }
    throw normalizeKnowsError(err)
  } finally {
    cleanup()
  }
}

export const httpClient = {
  request: knowsRequest,
  get: (url, opts = {}) => knowsRequest({ ...opts, url, method: 'GET' }),
  post: (url, body, opts = {}) => knowsRequest({ ...opts, url, method: 'POST', body }),
  put: (url, body, opts = {}) => knowsRequest({ ...opts, url, method: 'PUT', body }),
  del: (url, opts = {}) => knowsRequest({ ...opts, url, method: 'DELETE' }),
}

export default httpClient
