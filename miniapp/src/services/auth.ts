import { API_ENDPOINTS } from '../contracts'
import { request } from './http'
import {
  clearSession,
  getRefreshToken,
  getSessionSnapshot,
  setSession,
  type AuthSessionSnapshot
} from '../stores/session'

export interface AuthTokenPayload {
  accessToken: string
  refreshToken?: string
  expiresIn?: number
  sessionId?: string
  clientType?: string
  userId?: number
}

export interface WxLoginResult extends Partial<AuthTokenPayload> {
  bindRequired: boolean
  pendingOpenId?: string
}

export interface SmsSendResult {
  cooldownSeconds?: number
  message?: string
  [key: string]: unknown
}

function normalizeTokenPayload(payload: unknown): AuthTokenPayload {
  const p = (payload && typeof payload === 'object') ? (payload as unknown as Record<string, unknown>) : {}
  const accessToken = typeof p.accessToken === 'string' ? p.accessToken : ''
  if (!accessToken) {
    throw {
      code: 'AUTH_REQUIRED',
      message: '登录响应缺少凭证，请重试',
      traceId: typeof p.traceId === 'string' ? p.traceId : ''
    }
  }
  return {
    accessToken,
    refreshToken: typeof p.refreshToken === 'string' ? p.refreshToken : undefined,
    expiresIn: typeof p.expiresIn === 'number' ? p.expiresIn : undefined,
    sessionId: typeof p.sessionId === 'string' ? p.sessionId : undefined,
    clientType: typeof p.clientType === 'string' ? p.clientType : undefined,
    userId: typeof p.userId === 'number' ? p.userId : undefined
  }
}

function applySession(payload: AuthTokenPayload): AuthSessionSnapshot {
  return setSession({
    accessToken: payload.accessToken,
    refreshToken: payload.refreshToken ?? null,
    sessionId: payload.sessionId ?? null,
    clientType: payload.clientType ?? 'mini_program',
    userId: payload.userId ?? null
  })
}

export async function sendSmsCode(phone: string, scene = 'login'): Promise<SmsSendResult> {
  return request<SmsSendResult>({
    url: API_ENDPOINTS.sendSmsCode.path,
    method: 'POST',
    data: { phone, scene },
    skipAuthRefresh: true
  })
}

export async function loginBySms(phone: string, code: string): Promise<AuthSessionSnapshot> {
  const payload = await request<AuthTokenPayload>({
    url: API_ENDPOINTS.loginByPhoneCode.path,
    method: 'POST',
    data: { phone, code, clientType: 'mini_program' },
    skipAuthRefresh: true
  })
  return applySession(normalizeTokenPayload(payload))
}

export function getWxLoginCode(): Promise<string> {
  return new Promise((resolve, reject) => {
    if (typeof uni === 'undefined' || typeof uni.login !== 'function') {
      reject({ code: 'INTERNAL_ERROR', message: '当前环境不支持微信登录', traceId: '' })
      return
    }
    uni.login({
      provider: 'weixin',
      success: (res: any) => {
        const code = typeof res?.code === 'string' ? res.code : ''
        if (!code) {
          reject({ code: 'AUTH_REQUIRED', message: '微信登录失败，请重试', traceId: '' })
          return
        }
        resolve(code)
      },
      fail: (err: any) => {
        reject({
          code: 'AUTH_REQUIRED',
          message: typeof err?.errMsg === 'string' ? err.errMsg : '微信登录失败，请重试',
          traceId: ''
        })
      }
    })
  })
}

export async function loginByWeChat(phoneCode?: string): Promise<WxLoginResult> {
  const code = await getWxLoginCode()
  const payload = await request<WxLoginResult>({
    url: API_ENDPOINTS.loginByWeChatCode.path,
    method: 'POST',
    data: { code, phoneCode, clientType: 'mini_program' },
    skipAuthRefresh: true
  })
  const p = (payload && typeof payload === 'object') ? (payload as unknown as Record<string, unknown>) : {}
  if (p.bindRequired === true) {
    return {
      bindRequired: true,
      pendingOpenId: typeof p.pendingOpenId === 'string' ? p.pendingOpenId : undefined
    }
  }
  const tokenPayload = normalizeTokenPayload(p)
  applySession(tokenPayload)
  return { bindRequired: false, ...tokenPayload }
}

/**
 * Refresh using stored refresh token. Used by http 401 single-flight and by app bootstrap.
 * Throws on failure; caller decides whether to clear session / redirect.
 */
export async function refreshSession(): Promise<AuthSessionSnapshot> {
  const refreshToken = getRefreshToken()
  if (!refreshToken) {
    throw { code: 'AUTH_REQUIRED', message: '登录状态已失效，请重新登录', traceId: '' }
  }
  const payload = await request<AuthTokenPayload>({
    url: API_ENDPOINTS.refreshAuthSession.path,
    method: 'POST',
    data: { refreshToken, clientType: 'mini_program' },
    skipAuthRefresh: true
  })
  return applySession(normalizeTokenPayload(payload))
}

export async function logout(): Promise<void> {
  try {
    // Best-effort server logout; local cleanup must still happen on failure.
    await request({
      url: API_ENDPOINTS.logoutSession.path,
      method: 'POST',
      data: {},
      skipAuthRefresh: true
    })
  } finally {
    clearSession()
  }
}

export function getCurrentSession(): AuthSessionSnapshot {
  return getSessionSnapshot()
}
