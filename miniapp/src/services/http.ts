/**
 * HTTP client for Knows miniapp (M4 S1).
 * - Injects Authorization / X-Client-Type / X-Trace-Id.
 * - Unwraps AjaxResult and direct envelopes.
 * - Single-flight 401 refresh with queue replay.
 * - Auth whitelist endpoints never trigger refresh recursion.
 */

import { mapApiError, type KnowsErrorView } from '../utils/error-map'
import {
  clearSession,
  getAccessToken as getSessionAccessToken,
  getRefreshToken as getSessionRefreshToken,
  setSession
} from '../stores/session'
import { API_ENDPOINTS } from '../contracts'

export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'DELETE'

export interface RequestOptions<TBody = unknown> {
  url: string
  method?: HttpMethod
  data?: TBody
  header?: Record<string, string>
  timeout?: number
  /** When true, return raw response payload without envelope unwrapping. */
  raw?: boolean
  /** Skip 401 auto-refresh (used by auth endpoints to avoid dead loop). */
  skipAuthRefresh?: boolean
  /** Internal marker: this request is a replay after successful refresh. */
  _isRetryAfterRefresh?: boolean
}

export interface HttpErrorShape {
  code: string
  message: string
  traceId: string
  httpStatus?: number
  data?: unknown
}

export interface HttpClientConfig {
  baseUrl: string
  getAccessToken?: () => string | null | undefined
}

const DEFAULT_TIMEOUT = 15000

const AUTH_REFRESH_WHITELIST = new Set<string>([
  API_ENDPOINTS.sendSmsCode.path,
  API_ENDPOINTS.loginByPhoneCode.path,
  API_ENDPOINTS.loginByPassword.path,
  API_ENDPOINTS.loginByWeChatCode.path,
  API_ENDPOINTS.refreshAuthSession.path,
  API_ENDPOINTS.logoutSession.path
])

let clientConfig: HttpClientConfig = {
  baseUrl: '',
  getAccessToken: () => getSessionAccessToken()
}

let refreshPromise: Promise<void> | null = null
let authFailureHandler: ((error: HttpErrorShape) => void) | null = null

export function configureHttp(config: Partial<HttpClientConfig>): void {
  clientConfig = { ...clientConfig, ...config }
}

export function getHttpConfig(): HttpClientConfig {
  return { ...clientConfig }
}

export function setAuthFailureHandler(handler: ((error: HttpErrorShape) => void) | null): void {
  authFailureHandler = handler
}

export function createTraceId(): string {
  const ts = Date.now().toString(36)
  const rand = Math.random().toString(36).slice(2, 10)
  return `mp-${ts}-${rand}`
}

function joinUrl(baseUrl: string, url: string): string {
  if (/^https?:\/\//i.test(url)) return url
  const base = (baseUrl || '').replace(/\/+$/, '')
  const path = url.startsWith('/') ? url : `/${url}`
  return `${base}${path}`
}

function isPlainObject(v: unknown): v is Record<string, unknown> {
  return v !== null && typeof v === 'object' && !Array.isArray(v)
}

function normalizeUrlPath(url: string): string {
  const noQuery = url.split('?')[0].split('#')[0]
  if (/^https?:\/\//i.test(noQuery)) {
    try {
      return new URL(noQuery).pathname
    } catch {
      return noQuery
    }
  }
  return noQuery.startsWith('/') ? noQuery : `/${noQuery}`
}

export function isAuthWhitelistUrl(url: string): boolean {
  return AUTH_REFRESH_WHITELIST.has(normalizeUrlPath(url))
}

function isAuthError(err: unknown): boolean {
  if (!isPlainObject(err)) return false
  const status = Number(err.httpStatus)
  if (status === 401) return true
  const code = typeof err.code === 'string' ? err.code : ''
  return code === 'AUTH_REQUIRED'
    || code === 'AUTH_TOKEN_EXPIRED'
    || code === 'AUTH_SESSION_REVOKED'
    || code === 'AUTH_REFRESH_REPLAY'
    || code === 'AUTH_AUDIENCE_MISMATCH'
}

function toHttpErrorShape(err: unknown, fallbackTraceId = ''): HttpErrorShape {
  if (isPlainObject(err) && (typeof err.code === 'string' || typeof err.message === 'string')) {
    return {
      code: typeof err.code === 'string' ? err.code : 'INTERNAL_ERROR',
      message: typeof err.message === 'string' ? err.message : '请求失败，请稍后重试',
      traceId: typeof err.traceId === 'string' ? err.traceId : fallbackTraceId,
      httpStatus: typeof err.httpStatus === 'number' ? err.httpStatus : undefined,
      data: err.data
    }
  }
  return {
    code: 'INTERNAL_ERROR',
    message: '请求失败，请稍后重试',
    traceId: fallbackTraceId
  }
}

function notifyAuthExpired(error: HttpErrorShape): void {
  clearSession()
  if (authFailureHandler) {
    try { authFailureHandler(error) } catch { /* ignore handler errors */ }
    return
  }
  if (typeof uni !== 'undefined') {
    try {
      uni.showToast({ title: '登录已失效，请重新登录', icon: 'none' })
    } catch { /* noop */ }
    try {
      uni.reLaunch({ url: '/pages/login/index' })
    } catch { /* noop */ }
  }
}

/**
 * Unwrap backend response envelope.
 * Supports:
 * - AjaxResult: { code: number, msg: string, data: any }
 * - Direct error envelope: { code: string, message: string, traceId?: string }
 * - Raw payload (returned as-is)
 */
export function unwrapEnvelope<T>(payload: unknown): T {
  if (!isPlainObject(payload)) return payload as T

  // AjaxResult numeric code shape
  if (typeof payload.code === 'number') {
    const code = payload.code
    const msg = typeof payload.msg === 'string' ? payload.msg : (typeof payload.message === 'string' ? payload.message : '')
    if (code === 200 || code === 0) {
      return (payload.data !== undefined ? payload.data : payload) as T
    }
    const err: HttpErrorShape = {
      code: String(code),
      message: msg || '请求失败，请稍后重试',
      traceId: typeof payload.traceId === 'string' ? payload.traceId : '',
      httpStatus: code,
      data: payload.data
    }
    throw err
  }

  // String-code error envelope (contracts/ApiErrorResponse)
  if (typeof payload.code === 'string' && payload.code.trim()) {
    const hasErrorShape = typeof payload.message === 'string' && ('traceId' in payload || !('accessToken' in payload))
    if (hasErrorShape && !('accessToken' in payload) && !('turnId' in payload) && !('events' in payload) && !('data' in payload)) {
      const err: HttpErrorShape = {
        code: payload.code,
        message: (payload.message as string) || '请求失败，请稍后重试',
        traceId: typeof payload.traceId === 'string' ? payload.traceId : '',
        data: payload.data
      }
      throw err
    }
  }

  return payload as T
}

export function buildHeaders(extra?: Record<string, string>): Record<string, string> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    'X-Client-Type': 'mini_program',
    'X-Trace-Id': createTraceId(),
    ...(extra || {})
  }
  const token = clientConfig.getAccessToken?.() ?? getSessionAccessToken()
  if (token) headers['Authorization'] = `Bearer ${token}`
  return headers
}

function rawRequest<T = unknown>(options: RequestOptions): Promise<T> {
  const url = joinUrl(clientConfig.baseUrl, options.url)
  const header = buildHeaders(options.header)

  return new Promise<T>((resolve, reject) => {
    uni.request({
      url,
      method: (options.method || 'GET') as any,
      data: options.data as any,
      header,
      timeout: options.timeout ?? DEFAULT_TIMEOUT,
      success: (res: any) => {
        const status = Number(res?.statusCode || 0)
        const payload = res?.data
        if (status >= 200 && status < 300) {
          try {
            resolve(options.raw ? (payload as T) : unwrapEnvelope<T>(payload))
          } catch (e) {
            reject(e)
          }
          return
        }
        if (isPlainObject(payload)) {
          const err: HttpErrorShape = {
            code: typeof payload.code === 'string' ? payload.code : String(payload.code ?? status),
            message: typeof payload.message === 'string' ? payload.message : (typeof payload.msg === 'string' ? payload.msg : '请求失败，请稍后重试'),
            traceId: typeof payload.traceId === 'string' ? payload.traceId : (header['X-Trace-Id'] || ''),
            httpStatus: status,
            data: payload.data
          }
          reject(err)
          return
        }
        reject({
          code: String(status || 'HTTP_ERROR'),
          message: '请求失败，请稍后重试',
          traceId: header['X-Trace-Id'] || '',
          httpStatus: status,
          data: payload
        } as HttpErrorShape)
      },
      fail: (err: any) => {
        reject({
          code: 'NETWORK_ERROR',
          message: typeof err?.errMsg === 'string' ? err.errMsg : '网络异常，请稍后重试',
          traceId: header['X-Trace-Id'] || '',
          data: err
        } as HttpErrorShape)
      }
    })
  })
}

async function doRefreshSession(): Promise<void> {
  const refreshToken = getSessionRefreshToken()
  if (!refreshToken) {
    throw { code: 'AUTH_REQUIRED', message: '登录状态已失效，请重新登录', traceId: '' } satisfies HttpErrorShape
  }
  const payload = await rawRequest<Record<string, unknown>>({
    url: API_ENDPOINTS.refreshAuthSession.path,
    method: 'POST',
    data: { refreshToken, clientType: 'mini_program' },
    skipAuthRefresh: true,
    _isRetryAfterRefresh: true
  })
  const p = isPlainObject(payload) ? payload : {}
  const accessToken = typeof p.accessToken === 'string' ? p.accessToken : ''
  if (!accessToken) {
    throw { code: 'AUTH_REQUIRED', message: '登录状态已失效，请重新登录', traceId: '' } satisfies HttpErrorShape
  }
  setSession({
    accessToken,
    refreshToken: typeof p.refreshToken === 'string' ? p.refreshToken : null,
    sessionId: typeof p.sessionId === 'string' ? p.sessionId : null,
    clientType: typeof p.clientType === 'string' ? p.clientType : 'mini_program',
    userId: typeof p.userId === 'number' ? p.userId : null
  })
}

async function refreshSessionSingleFlight(): Promise<void> {
  if (!refreshPromise) {
    refreshPromise = doRefreshSession().finally(() => {
      refreshPromise = null
    })
  }
  return refreshPromise
}

export function isRefreshingSession(): boolean {
  return refreshPromise !== null
}

export function resetHttpAuthStateForTest(): void {
  refreshPromise = null
  authFailureHandler = null
}

export async function request<T = unknown>(options: RequestOptions): Promise<T> {
  try {
    return await rawRequest<T>(options)
  } catch (err) {
    const shaped = toHttpErrorShape(err)
    const shouldTryRefresh =
      !options.skipAuthRefresh
      && !options._isRetryAfterRefresh
      && !isAuthWhitelistUrl(options.url)
      && isAuthError(shaped)

    if (!shouldTryRefresh) {
      throw normalizeThrownError(err, shaped)
    }

    try {
      await refreshSessionSingleFlight()
    } catch (refreshErr) {
      const refreshShaped = toHttpErrorShape(refreshErr, shaped.traceId)
      notifyAuthExpired(refreshShaped)
      throw normalizeThrownError(refreshErr, refreshShaped)
    }

    // Replay once with the new access token.
    try {
      return await rawRequest<T>({ ...options, _isRetryAfterRefresh: true })
    } catch (replayErr) {
      const replayShaped = toHttpErrorShape(replayErr, shaped.traceId)
      // If replay still fails with auth error (e.g. revoked), treat as expired.
      if (isAuthError(replayShaped) && !isAuthWhitelistUrl(options.url)) {
        notifyAuthExpired(replayShaped)
      }
      throw normalizeThrownError(replayErr, replayShaped)
    }
  }
}

function normalizeThrownError(original: unknown, shaped: HttpErrorShape): HttpErrorShape {
  // Attach mapped message for known codes while preserving original code/traceId for callers.
  const view: KnowsErrorView = mapApiError(shaped, shaped.message)
  const merged: HttpErrorShape = {
    ...shaped,
    code: shaped.code || view.code,
    message: view.message || shaped.message,
    traceId: shaped.traceId || view.traceId,
    httpStatus: shaped.httpStatus ?? view.httpStatus
  }
  // Preserve non-enumerable/extra fields not needed; keep it plain.
  if (isPlainObject(original) && original.data !== undefined && merged.data === undefined) {
    merged.data = original.data
  }
  return merged
}

export const http = {
  get: <T = unknown>(url: string, data?: unknown, header?: Record<string, string>) =>
    request<T>({ url, method: 'GET', data, header }),
  post: <T = unknown>(url: string, data?: unknown, header?: Record<string, string>) =>
    request<T>({ url, method: 'POST', data, header }),
  put: <T = unknown>(url: string, data?: unknown, header?: Record<string, string>) =>
    request<T>({ url, method: 'PUT', data, header }),
  del: <T = unknown>(url: string, data?: unknown, header?: Record<string, string>) =>
    request<T>({ url, method: 'DELETE', data, header }),
  request
}
