import { describe, it, expect, beforeEach, vi } from 'vitest'
import {
  getAccessToken,
  setSession,
  clearSession,
  singleFlightRefresh,
  configureRefreshHandler,
  subscribeAuthSession,
  resetAuthSessionForTest,
} from '@/knows-core/authSession'
import { knowsRequest } from '@/knows-core/httpClient'

describe('M3 knows-core authSession 单飞刷新与内存令牌隔离', () => {
  beforeEach(() => {
    resetAuthSessionForTest()
  })

  it('并发 5 次 401 请求仅触发 1 次单飞刷新，并保留原 Idempotency-Key 重放写请求', async () => {
    setSession({ accessToken: 'expired-token', sessionId: 'sid-1', clientType: 'web' }, { broadcast: false })

    let refreshCount = 0
    configureRefreshHandler(async () => {
      refreshCount += 1
      await new Promise((r) => setTimeout(r, 15))
      return { accessToken: 'fresh-token-v2', sessionId: 'sid-1', clientType: 'web', expiresIn: 900 }
    })

    const observedIdempKeys = new Map()
    const fetchMock = vi.fn(async (url, init) => {
      const idx = url.slice(-1)
      const auth = init.headers.Authorization
      const idempKey = init.headers['Idempotency-Key']
      if (!observedIdempKeys.has(idx)) observedIdempKeys.set(idx, [])
      observedIdempKeys.get(idx).push(idempKey)

      if (auth === 'Bearer expired-token') {
        return new Response(
          JSON.stringify({ code: 'AUTH_TOKEN_EXPIRED', message: '已过期', traceId: 't-1' }),
          { status: 401, headers: { 'content-type': 'application/json' } }
        )
      }
      return new Response(
        JSON.stringify({ code: 200, data: { ok: true, idx } }),
        { status: 200, headers: { 'content-type': 'application/json' } }
      )
    })

    const results = await Promise.all(
      [1, 2, 3, 4, 5].map((i) =>
        knowsRequest({
          url: `/knows/demo/write/${i}`,
          method: 'POST',
          body: { i },
          baseURL: 'http://unit.test',
          fetchImpl: fetchMock,
        })
      )
    )

    expect(refreshCount).toBe(1)
    expect(getAccessToken()).toBe('fresh-token-v2')
    expect(results.map((r) => r.ok)).toEqual([true, true, true, true, true])
    // 每个写请求重放时必须保持完全相同的 Idempotency-Key
    for (const [, keys] of observedIdempKeys.entries()) {
      expect(keys).toHaveLength(2)
      expect(keys[0]).toBeTruthy()
      expect(keys[0]).toBe(keys[1])
    }
    expect(globalThis.localStorage).toBeUndefined()
  })

  it('刷新失败清场内存 Token 并通知登出订阅者', async () => {
    setSession({ accessToken: 'old-token', sessionId: 'sid-2', clientType: 'web' }, { broadcast: false })
    const events = []
    const unsub = subscribeAuthSession((evt) => events.push(evt))

    configureRefreshHandler(async () => {
      throw { code: 'AUTH_REFRESH_REPLAY', message: '重放检测', httpStatus: 401 }
    })

    await expect(singleFlightRefresh()).rejects.toMatchObject({ code: 'AUTH_REFRESH_REPLAY' })
    expect(getAccessToken()).toBe('')
    expect(events.some((e) => e.type === 'LOGOUT')).toBe(true)

    clearSession({ broadcast: false })
    unsub()
  })
})
