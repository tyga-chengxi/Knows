import { describe, it, expect, beforeEach, vi } from 'vitest'
import { request, configureHttp, resetHttpAuthStateForTest } from '../src/services/http'
import {
  clearSession,
  getAccessToken,
  getRefreshToken,
  hydrateSessionFromStorage,
  resetSessionMemoryForTest,
  setSession,
  STORAGE_KEYS
} from '../src/stores/session'

type UniRequestOptions = {
  url: string
  method?: string
  data?: any
  header?: Record<string, string>
  timeout?: number
  success?: (res: any) => void
  fail?: (err: any) => void
}

function createUniMock() {
  const storage = new Map<string, any>()
  const requestMock = vi.fn()
  const showToast = vi.fn()
  const reLaunch = vi.fn()
  const uniMock = {
    request: requestMock,
    showToast,
    reLaunch,
    getStorageSync: (key: string) => (storage.has(key) ? storage.get(key) : ''),
    setStorageSync: (key: string, value: any) => { storage.set(key, value) },
    removeStorageSync: (key: string) => { storage.delete(key) }
  }
  return { uniMock, storage, requestMock, showToast, reLaunch }
}

function okResponse(data: any, statusCode = 200) {
  return { statusCode, data: { code: 200, msg: 'ok', data } }
}

function errResponse(statusCode: number, payload: any) {
  return { statusCode, data: payload }
}

describe('auth refresh (S1)', () => {
  let storage: Map<string, any>
  let requestMock: ReturnType<typeof vi.fn>

  beforeEach(() => {
    resetSessionMemoryForTest()
    resetHttpAuthStateForTest()
    const mock = createUniMock()
    storage = mock.storage
    requestMock = mock.requestMock
    ;(globalThis as any).uni = mock.uniMock

    configureHttp({
      baseUrl: 'https://api.test',
      getAccessToken: () => getAccessToken()
    })

    // Seed logged-in session (access in memory, refresh in storage/memory)
    storage.set(STORAGE_KEYS.refreshToken, 'refresh-old')
    storage.set(STORAGE_KEYS.sessionId, 'sid-1')
    storage.set(STORAGE_KEYS.clientType, 'mini_program')
    storage.set(STORAGE_KEYS.userId, '1001')
    hydrateSessionFromStorage()
    setSession({
      accessToken: 'access-old',
      refreshToken: 'refresh-old',
      sessionId: 'sid-1',
      clientType: 'mini_program',
      userId: 1001
    })
  })

  it('并发 3 个请求同时 401 时只触发 1 次 refresh，并全部重放成功', async () => {
    let protectedCallCount = 0
    let refreshCallCount = 0

    requestMock.mockImplementation((options: UniRequestOptions) => {
      const url = String(options.url)
      if (url.includes('/knows/auth/refresh')) {
        refreshCallCount += 1
        // Return a fresh token pair.
        options.success?.(okResponse({
          accessToken: 'access-new',
          refreshToken: 'refresh-new',
          sessionId: 'sid-2',
          clientType: 'mini_program',
          userId: 1001,
          expiresIn: 7200
        }))
        return
      }

      if (url.includes('/knows/protected/resource')) {
        protectedCallCount += 1
        const auth = options.header?.Authorization
        if (auth === 'Bearer access-old') {
          options.success?.(errResponse(401, {
            code: 'AUTH_TOKEN_EXPIRED',
            message: 'token expired',
            traceId: 't-expired'
          }))
          return
        }
        if (auth === 'Bearer access-new') {
          options.success?.(okResponse({ value: 'ok', seenAuth: auth }))
          return
        }
        options.success?.(errResponse(401, { code: 'AUTH_REQUIRED', message: 'no auth', traceId: 't-noauth' }))
        return
      }

      options.fail?.({ errMsg: 'unexpected url ' + url })
    })

    const p1 = request<{ value: string }>({ url: '/knows/protected/resource', method: 'GET' })
    const p2 = request<{ value: string }>({ url: '/knows/protected/resource', method: 'GET' })
    const p3 = request<{ value: string }>({ url: '/knows/protected/resource', method: 'GET' })

    const results = await Promise.all([p1, p2, p3])

    expect(refreshCallCount).toBe(1)
    expect(results.map(r => r.value)).toEqual(['ok', 'ok', 'ok'])
    // 3 initial 401s + 3 replay successes = 6 calls to protected endpoint
    expect(protectedCallCount).toBe(6)
    expect(getAccessToken()).toBe('access-new')
    expect(getRefreshToken()).toBe('refresh-new')
    expect(storage.get(STORAGE_KEYS.refreshToken)).toBe('refresh-new')
  })

  it('refresh 失败后状态置为未登录且清空 token/storage，并跳转登录页', async () => {
    let refreshCallCount = 0
    requestMock.mockImplementation((options: UniRequestOptions) => {
      const url = String(options.url)
      if (url.includes('/knows/auth/refresh')) {
        refreshCallCount += 1
        options.success?.(errResponse(401, {
          code: 'AUTH_REFRESH_REPLAY',
          message: 'refresh replayed',
          traceId: 't-replay'
        }))
        return
      }
      if (url.includes('/knows/protected/resource')) {
        options.success?.(errResponse(401, {
          code: 'AUTH_TOKEN_EXPIRED',
          message: 'token expired',
          traceId: 't-expired'
        }))
        return
      }
      options.fail?.({ errMsg: 'unexpected url ' + url })
    })

    await expect(
      request({ url: '/knows/protected/resource', method: 'GET' })
    ).rejects.toMatchObject({ code: 'AUTH_REFRESH_REPLAY' })

    expect(refreshCallCount).toBe(1)
    expect(getAccessToken()).toBeNull()
    expect(getRefreshToken()).toBeNull()
    expect(storage.get(STORAGE_KEYS.refreshToken)).toBeUndefined()
    expect(storage.get(STORAGE_KEYS.sessionId)).toBeUndefined()
    expect(storage.get(STORAGE_KEYS.clientType)).toBeUndefined()
    expect(storage.get(STORAGE_KEYS.userId)).toBeUndefined()

    const uniMock = (globalThis as any).uni
    expect(uniMock.reLaunch).toHaveBeenCalledWith({ url: '/pages/login/index' })
    expect(uniMock.showToast).toHaveBeenCalled()
  })

  it('白名单接口 401 不触发递归刷新', async () => {
    let refreshCallCount = 0
    requestMock.mockImplementation((options: UniRequestOptions) => {
      const url = String(options.url)
      if (url.includes('/knows/auth/refresh')) {
        refreshCallCount += 1
        options.success?.(okResponse({ accessToken: 'should-not-happen' }))
        return
      }
      if (url.includes('/knows/auth/login/phone')) {
        options.success?.(errResponse(401, {
          code: 'AUTH_SMS_CODE_INVALID',
          message: '验证码错误',
          traceId: 't-login'
        }))
        return
      }
      options.fail?.({ errMsg: 'unexpected url ' + url })
    })

    // Even without skipAuthRefresh, whitelist auth endpoint must not trigger refresh loop.
    await expect(
      request({
        url: '/knows/auth/login/phone',
        method: 'POST',
        data: { phone: '13800000000', code: '123456' }
      })
    ).rejects.toMatchObject({ code: 'AUTH_SMS_CODE_INVALID' })

    expect(refreshCallCount).toBe(0)
    // Session should remain intact (whitelist failure should not clear it)
    expect(getAccessToken()).toBe('access-old')
    expect(getRefreshToken()).toBe('refresh-old')
  })
})
