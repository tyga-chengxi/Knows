import { API_ENDPOINTS } from '@knows/contracts/api-paths'
import { validateAuthTokenResponse } from '@knows/contracts/validators'
import { getToken as getLegacyToken } from '@/utils/auth'
import { normalizeKnowsError } from './errorMapper'

export const AUTH_CHANNEL_NAME = 'knows-auth'
export const CSRF_HEADER_NAME = 'X-Knows-Csrf'
export const CSRF_COOKIE_NAME = 'KNOWS_CSRF'
export const CLIENT_TYPE_HEADER = 'X-Client-Type'

let accessToken = ''
let sessionId = ''
let clientType = 'web'
let csrfToken = ''
let expiresAt = 0
let refreshInFlight = null
let customRefreshHandler = null
let broadcastChannel = null
const listeners = new Set()

const getBaseApiUrl = () => import.meta.env?.VITE_APP_BASE_API || '/dev-api'

function readCookie(name) {
  if (typeof document === 'undefined' || !document.cookie) return ''
  const target = `${name}=`
  for (const part of document.cookie.split(';')) {
    const trimmed = part.trim()
    if (trimmed.startsWith(target)) return decodeURIComponent(trimmed.slice(target.length))
  }
  return ''
}

function randomHex() {
  if (typeof globalThis.crypto?.randomUUID === 'function') return globalThis.crypto.randomUUID().replace(/-/g, '')
  return `${Date.now().toString(36)}${Math.random().toString(36).slice(2, 14)}`
}

function notify(evt) {
  for (const fn of listeners) {
    try { fn(evt) } catch { /* 忽略监听异常 */ }
  }
}

function postBroadcast(msg) {
  const ch = initAuthBroadcastChannel()
  if (!ch) return
  try { ch.postMessage(msg) } catch { /* 忽略已关闭频道 */ }
}

/** 初始化跨标签页 BroadcastChannel 同步（幂等） */
export function initAuthBroadcastChannel() {
  if (broadcastChannel) return broadcastChannel
  if (typeof globalThis.BroadcastChannel !== 'function') return null
  broadcastChannel = new globalThis.BroadcastChannel(AUTH_CHANNEL_NAME)
  broadcastChannel.onmessage = (evt) => {
    const msg = evt?.data
    if (!msg || typeof msg !== 'object') return
    if (msg.type === 'TOKEN_UPDATED' && typeof msg.accessToken === 'string') {
      accessToken = msg.accessToken
      sessionId = msg.sessionId || sessionId
      clientType = msg.clientType || clientType
      expiresAt = Number(msg.expiresAt) || 0
      notify({ type: 'TOKEN_UPDATED', accessToken, sessionId, clientType, fromBroadcast: true })
    } else if (msg.type === 'LOGOUT') {
      accessToken = ''
      sessionId = ''
      expiresAt = 0
      notify({ type: 'LOGOUT', reason: msg.reason || 'broadcast', fromBroadcast: true })
    }
  }
  return broadcastChannel
}

export function destroyAuthBroadcastChannel() {
  if (!broadcastChannel) return
  try { broadcastChannel.close() } catch { /* 忽略 */ }
  broadcastChannel = null
}

export function subscribeAuthSession(listener) {
  if (typeof listener !== 'function') return () => {}
  initAuthBroadcastChannel()
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/** 内存 Access Token（绝不写入 localStorage） */
export function getAccessToken() { return accessToken }
/** 过渡期兼容：优先内存 Token，缺失时回落旧 Admin-Token Cookie */
export function getEffectiveToken() { return accessToken || getLegacyToken() || '' }
export function hasMemoryToken() { return Boolean(accessToken) }
export function getAuthSessionMeta() { return { sessionId, clientType, expiresAt, hasToken: Boolean(accessToken) } }

/** 读取或生成 CSRF 双提交 Token（优先复用 KNOWS_CSRF Cookie） */
export function getCsrfToken() {
  const cookieVal = readCookie(CSRF_COOKIE_NAME)
  if (cookieVal) { csrfToken = cookieVal; return csrfToken }
  if (!csrfToken) csrfToken = randomHex()
  return csrfToken
}

export function setCsrfToken(token) { csrfToken = typeof token === 'string' ? token : '' }

export function getAuthHeaders({ includeCsrf = false, includeClientType = false } = {}) {
  const headers = {}
  const token = getEffectiveToken()
  if (token) headers.Authorization = `Bearer ${token}`
  if (includeCsrf) headers[CSRF_HEADER_NAME] = getCsrfToken()
  if (includeClientType && clientType) headers[CLIENT_TYPE_HEADER] = clientType
  return headers
}

export function setSession(payload = {}, { broadcast = true } = {}) {
  if (typeof payload.accessToken === 'string') accessToken = payload.accessToken
  if (payload.sessionId !== undefined) sessionId = String(payload.sessionId || '')
  if (payload.clientType) clientType = String(payload.clientType)
  if (payload.csrfToken) csrfToken = String(payload.csrfToken)
  if (Number.isFinite(Number(payload.expiresAt))) expiresAt = Number(payload.expiresAt)
  else if (Number.isFinite(Number(payload.expiresIn)) && Number(payload.expiresIn) > 0) expiresAt = Date.now() + Number(payload.expiresIn) * 1000
  notify({ type: 'TOKEN_UPDATED', accessToken, sessionId, clientType, fromBroadcast: false })
  if (broadcast && accessToken) postBroadcast({ type: 'TOKEN_UPDATED', accessToken, sessionId, clientType, expiresAt })
}

export function clearSession({ broadcast = true, reason = 'logout' } = {}) {
  accessToken = ''
  sessionId = ''
  expiresAt = 0
  notify({ type: 'LOGOUT', reason, fromBroadcast: false })
  if (broadcast) postBroadcast({ type: 'LOGOUT', reason })
}

export function configureRefreshHandler(handler) {
  customRefreshHandler = typeof handler === 'function' ? handler : null
}

async function defaultRefreshRequest() {
  const res = await fetch(`${getBaseApiUrl()}${API_ENDPOINTS.refreshAuthSession.path}`, {
    method: API_ENDPOINTS.refreshAuthSession.method,
    credentials: 'include',
    headers: { 'Content-Type': 'application/json', [CSRF_HEADER_NAME]: getCsrfToken(), [CLIENT_TYPE_HEADER]: clientType || 'web', 'X-Knows-Envelope': 'v2' },
  })
  const raw = await res.json().catch(() => null)
  if (!res.ok) throw normalizeKnowsError(raw || { status: res.status }, { httpStatus: res.status })
  if (raw && typeof raw.code === 'number' && raw.code !== 200) throw normalizeKnowsError(raw, { httpStatus: raw.code })
  const payload = raw && typeof raw === 'object' && raw.data !== undefined && raw.code === 200 ? raw.data : raw
  return validateAuthTokenResponse(payload)
}

/** 单飞刷新：并发 401 复用同一刷新 Promise，失败清空并广播下线 */
export function singleFlightRefresh(refresher) {
  if (refreshInFlight) return refreshInFlight
  const runner = typeof refresher === 'function' ? refresher : (customRefreshHandler || defaultRefreshRequest)
  refreshInFlight = Promise.resolve()
    .then(() => runner())
    .then((res) => {
      const validated = validateAuthTokenResponse(res)
      setSession(validated, { broadcast: true })
      return validated
    })
    .catch((err) => {
      const mapped = normalizeKnowsError(err)
      clearSession({ broadcast: true, reason: mapped.code || 'refresh_failed' })
      throw mapped
    })
    .finally(() => { refreshInFlight = null })
  return refreshInFlight
}

export function resetAuthSessionForTest() {
  accessToken = ''; sessionId = ''; clientType = 'web'; csrfToken = ''; expiresAt = 0
  refreshInFlight = null; customRefreshHandler = null; listeners.clear()
  destroyAuthBroadcastChannel()
}
