// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { sendChatMessage } from '@/api/knows/chat'
import { requestStream } from '@/utils/stream'

vi.mock('@/api/knows/chat', () => ({
  sendChatMessage: vi.fn()
}))

const encoder = new TextEncoder()

function createStreamResponse(chunks, { ok = true, status = 200, contentType = 'text/event-stream', headers } = {}) {
  const body = new ReadableStream({
    start(controller) {
      for (const chunk of chunks) {
        controller.enqueue(typeof chunk === 'string' ? encoder.encode(chunk) : chunk)
      }
      controller.close()
    }
  })
  return {
    ok,
    status,
    body,
    headers: headers || { get: (key) => (key.toLowerCase() === 'content-type' ? contentType : null) }
  }
}

describe('requestStream 契约补强', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('旧两参调用保持不带第三参 signal，并在完成时调用 onSettled 且清理 abort 监听', async () => {
    sendChatMessage.mockResolvedValue(
      createStreamResponse(['data: {"type":"delta","content":"ok"}\n', 'data: {"type":"done","ended":false}\n'])
    )
    const external = new AbortController()
    const addSpy = vi.spyOn(external.signal, 'addEventListener')
    const removeSpy = vi.spyOn(external.signal, 'removeEventListener')

    const onEnd = vi.fn()
    const onError = vi.fn()
    const onSettled = vi.fn()
    await requestStream({
      sessionId: 'session-legacy',
      content: '旧调用',
      onEnd,
      onError,
      onSettled,
      signal: external.signal
    })

    expect(sendChatMessage).toHaveBeenCalledTimes(1)
    expect(sendChatMessage.mock.calls[0]).toHaveLength(3)
    expect(sendChatMessage.mock.calls[0][2]).toBeInstanceOf(AbortSignal)
    expect(addSpy).toHaveBeenCalled()
    expect(removeSpy).toHaveBeenCalled()
    expect(onEnd).toHaveBeenCalledWith({ type: 'done', ended: false })
    expect(onError).not.toHaveBeenCalled()
    expect(onSettled).toHaveBeenCalledTimes(1)

    sendChatMessage.mockResolvedValueOnce(createStreamResponse(['data: {"type":"done","ended":false}']))
    await requestStream({
      sessionId: 'session-two-args',
      content: '兼容旧两参',
      onError
    })
    expect(sendChatMessage.mock.calls[1]).toHaveLength(2)
  })

  it('外部取消信号触发 AbortError，onSettled 仅结算一次且不泄漏监听', async () => {
    const external = new AbortController()
    sendChatMessage.mockImplementation(
      (sessionId, content, signal) =>
        new Promise((resolve, reject) => {
          signal.addEventListener('abort', () => {
            const err = new Error('aborted')
            err.name = 'AbortError'
            reject(err)
          })
        })
    )
    const onStart = vi.fn()
    const onError = vi.fn()
    const onSettled = vi.fn()

    const pending = requestStream({
      sessionId: 'session-cancel',
      content: '取消我',
      onStart,
      onError,
      onSettled,
      signal: external.signal
    })
    external.abort()
    await pending

    expect(onStart).not.toHaveBeenCalled()
    expect(onError).toHaveBeenCalledTimes(1)
    expect(onError.mock.calls[0][0].name).toBe('AbortError')
    expect(onSettled).toHaveBeenCalledTimes(1)
  })

  it('超时中止在途请求并回报 TimeoutError', async () => {
    sendChatMessage.mockImplementation(() => new Promise(() => {}))
    const onError = vi.fn()
    const onSettled = vi.fn()

    await requestStream({
      sessionId: 'session-timeout',
      content: '超时',
      onError,
      onSettled,
      timeoutMs: 15
    })

    expect(onError).toHaveBeenCalledTimes(1)
    expect(onError.mock.calls[0][0].name).toBe('TimeoutError')
    expect(onError.mock.calls[0][0].code).toBe('ETIMEDOUT')
    expect(onError.mock.calls[0][0].message).toContain('超时')
    expect(onSettled).toHaveBeenCalledTimes(1)
  })

  it('HTTP 200 JSON 非 200 统一走错误分支，401 保留鉴权元数据', async () => {
    sendChatMessage.mockResolvedValueOnce({
      ok: true,
      status: 200,
      headers: { get: () => 'application/json; charset=utf-8' },
      json: vi.fn().mockResolvedValue({ code: 500, msg: '服务器开小差了' })
    })
    const onStart = vi.fn()
    const onError = vi.fn()
    const onSettled = vi.fn()
    await requestStream({
      sessionId: 'session-json-500',
      content: '触发 200 JSON 500',
      onStart,
      onError,
      onSettled
    })

    expect(onStart).not.toHaveBeenCalled()
    expect(onError).toHaveBeenCalledTimes(1)
    expect(onError.mock.calls[0][0].status).toBe(500)
    expect(onError.mock.calls[0][0].userMessage).toBe('服务器开小差了')
    expect(onSettled).toHaveBeenCalledTimes(1)

    sendChatMessage.mockResolvedValueOnce({
      ok: true,
      status: 200,
      headers: { get: () => 'application/json' },
      json: vi.fn().mockResolvedValue({ code: 401, msg: '登录已过期' })
    })
    const onError401 = vi.fn()
    await requestStream({
      sessionId: 'session-json-401',
      content: '触发 200 JSON 401',
      onError: onError401
    })
    const err401 = onError401.mock.calls[0][0]
    expect(err401.status).toBe(401)
    expect(err401.authError).toBe(true)
    expect(err401.reason).toBe('UNAUTHORIZED')
    expect(err401.userMessage).toBe('登录已过期')
  })

  it('流末尾残余 buffer 补发 delta 与 error 事件并通过 onSettled 结算', async () => {
    sendChatMessage.mockResolvedValueOnce(
      createStreamResponse(['data: {"type":"delta","content":"尾部增量"}'])
    )
    const onToken = vi.fn()
    const onError = vi.fn()
    const onSettled = vi.fn()
    await requestStream({
      sessionId: 'session-tail-delta',
      content: '尾部 delta',
      onToken,
      onError,
      onSettled
    })

    expect(onToken).toHaveBeenCalledWith('尾部增量')
    expect(onError).not.toHaveBeenCalled()
    expect(onSettled).toHaveBeenCalledTimes(1)

    sendChatMessage.mockResolvedValueOnce(
      createStreamResponse(['data: {"type":"error","message":"模型调用失败"}'])
    )
    const onTileError = vi.fn()
    const onSettledError = vi.fn()
    await requestStream({
      sessionId: 'session-tail-error',
      content: '尾部 error',
      onError: onTileError,
      onSettled: onSettledError
    })

    expect(onTileError).toHaveBeenCalledTimes(1)
    expect(onTileError.mock.calls[0][0].message).toBe('模型调用失败')
    expect(onSettledError).toHaveBeenCalledTimes(1)
  })
})
