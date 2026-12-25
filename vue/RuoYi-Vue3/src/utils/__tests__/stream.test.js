import { beforeEach, describe, expect, it, vi } from 'vitest'
import { sendChatMessage } from '@/api/knows/chat'
import { requestStream } from '@/utils/stream'

vi.mock('@/api/knows/chat', () => ({
  sendChatMessage: vi.fn()
}))

const encoder = new TextEncoder()

function createStreamResponse(chunks, { ok = true, status = 200 } = {}) {
  const body = new ReadableStream({
    start(controller) {
      for (const chunk of chunks) {
        controller.enqueue(typeof chunk === 'string' ? encoder.encode(chunk) : chunk)
      }
      controller.close()
    }
  })
  return { ok, status, body }
}

describe('requestStream', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('按顺序派发 onStart -> onIntent -> onToken -> onEnd 并忽略 ping 与非 data 行', async () => {
    const events = []
    sendChatMessage.mockResolvedValue(
      createStreamResponse([
        [
          'event: message',
          ': keep-alive',
          '',
          'data:   ',
          'data: {"type":"intent","intent":"FOLLOW_UP","label":"压力追问"}',
          'data: {"type":"ping"}',
          'data: {"type":"delta","content":"第一段"}',
          'data: {"type":"delta"}',
          'data: {"type":"delta","content":"第二段"}',
          'data: {"type":"done","questionScore":88,"ended":false}',
          ''
        ].join('\n')
      ])
    )

    const onStart = vi.fn(() => events.push('start'))
    const onIntent = vi.fn((payload) => events.push(`intent:${payload.intent}`))
    const onToken = vi.fn((token) => events.push(`token:${token}`))
    const onEnd = vi.fn((payload) => events.push(`end:${payload.questionScore}`))
    const onError = vi.fn()

    await requestStream({
      sessionId: 'session-01',
      content: '请开始后端模拟面试',
      onStart,
      onIntent,
      onToken,
      onEnd,
      onError
    })

    expect(sendChatMessage).toHaveBeenCalledTimes(1)
    expect(sendChatMessage).toHaveBeenCalledWith('session-01', '请开始后端模拟面试')
    expect(events).toEqual([
      'start',
      'intent:FOLLOW_UP',
      'token:第一段',
      'token:',
      'token:第二段',
      'end:88'
    ])
    expect(onIntent).toHaveBeenCalledWith({
      type: 'intent',
      intent: 'FOLLOW_UP',
      label: '压力追问'
    })
    expect(onEnd).toHaveBeenCalledWith({
      type: 'done',
      questionScore: 88,
      ended: false
    })
    expect(onError).not.toHaveBeenCalled()
  })

  it('正确拼接跨 chunk 断行与多字节 UTF-8 字符', async () => {
    const payload = [
      'data: {"type":"intent","intent":"TECH_DEEP_DIVE"}',
      'data: {"type":"delta","content":"高并发场景下的分布式锁设计"}',
      'data: {"type":"done","ended":false,"message":"本轮结束"}',
      ''
    ].join('\n')
    const fullBytes = encoder.encode(payload)

    // 定位多字节中文字符 "分" (UTF-8: 0xE5 0x88 0x86)，故意在其字节中间切分 chunk
    const targetBytes = encoder.encode('分')
    const splitPos = fullBytes.findIndex(
      (_, i) =>
        fullBytes[i] === targetBytes[0] &&
        fullBytes[i + 1] === targetBytes[1] &&
        fullBytes[i + 2] === targetBytes[2]
    )
    expect(splitPos).toBeGreaterThan(0)

    const chunks = [
      fullBytes.slice(0, 17), // 在第一行 JSON 中间断行
      fullBytes.slice(17, splitPos + 1), // 切在 "分" 第 1 个字节后
      fullBytes.slice(splitPos + 1, splitPos + 2), // 切在 "分" 第 2 个字节后
      fullBytes.slice(splitPos + 2, splitPos + 24), // 跨第二行与第三行
      fullBytes.slice(splitPos + 24)
    ]

    sendChatMessage.mockResolvedValue(createStreamResponse(chunks))

    const onStart = vi.fn()
    const onIntent = vi.fn()
    const onToken = vi.fn()
    const onEnd = vi.fn()
    const onError = vi.fn()

    await requestStream({
      sessionId: 'session-utf8',
      content: '介绍一下分布式锁',
      onStart,
      onIntent,
      onToken,
      onEnd,
      onError
    })

    expect(onStart).toHaveBeenCalledTimes(1)
    expect(onIntent).toHaveBeenCalledWith({ type: 'intent', intent: 'TECH_DEEP_DIVE' })
    expect(onToken).toHaveBeenCalledTimes(1)
    expect(onToken).toHaveBeenCalledWith('高并发场景下的分布式锁设计')
    expect(onToken.mock.calls[0][0]).not.toContain('\uFFFD')
    expect(onEnd).toHaveBeenCalledWith({
      type: 'done',
      ended: false,
      message: '本轮结束'
    })
    expect(onError).not.toHaveBeenCalled()
  })

  it('流结束无尾随换行时仍处理末尾残余 buffer 中的 done 事件', async () => {
    sendChatMessage.mockResolvedValue(
      createStreamResponse([
        'data: {"type":"delta","content":"回答完毕"}\n',
        'data: {"type":"done","ended":true,"questionScore":92}'
      ])
    )

    const onToken = vi.fn()
    const onEnd = vi.fn()
    const onError = vi.fn()

    await requestStream({
      sessionId: 'session-tail-done',
      content: '结束本轮',
      onToken,
      onEnd,
      onError
    })

    expect(onToken).toHaveBeenCalledWith('回答完毕')
    expect(onEnd).toHaveBeenCalledWith({
      type: 'done',
      ended: true,
      questionScore: 92
    })
    expect(onError).not.toHaveBeenCalled()
  })

  it('流结束无尾随换行时处理末尾残余 buffer 中的 intent 事件并容忍残余畸形 JSON', async () => {
    sendChatMessage.mockResolvedValueOnce(
      createStreamResponse(['data: {"type":"intent","intent":"CHITCHAT"}'])
    )

    const onIntent = vi.fn()
    const onError = vi.fn()

    await requestStream({
      sessionId: 'session-tail-intent',
      content: '你好',
      onIntent,
      onError
    })

    expect(onIntent).toHaveBeenCalledWith({ type: 'intent', intent: 'CHITCHAT' })
    expect(onError).not.toHaveBeenCalled()

    sendChatMessage.mockResolvedValueOnce(
      createStreamResponse(['data: {"type":"done", broken'])
    )

    const onEnd = vi.fn()
    await requestStream({
      sessionId: 'session-tail-broken',
      content: '异常截断',
      onEnd,
      onError
    })

    expect(onEnd).not.toHaveBeenCalled()
    expect(onError).not.toHaveBeenCalled()
  })

  it('单条畸形 JSON 容错且不影响后续合法事件', async () => {
    sendChatMessage.mockResolvedValue(
      createStreamResponse([
        'data: {"type":"delta","content":"前半句"}\n',
        'data: {invalid-json-payload\n',
        'data: {"type":"delta","content":"后半句"}\n',
        'data: {"type":"done","ended":false}\n'
      ])
    )

    const tokens = []
    const onEnd = vi.fn()
    const onError = vi.fn()

    await requestStream({
      sessionId: 'session-malformed',
      content: '继续',
      onToken: (t) => tokens.push(t),
      onEnd,
      onError
    })

    expect(tokens).toEqual(['前半句', '后半句'])
    expect(onEnd).toHaveBeenCalledWith({ type: 'done', ended: false })
    expect(onError).not.toHaveBeenCalled()
  })

  it('收到 error 事件时调用 onError 并在缺省 message 时使用默认文案', async () => {
    sendChatMessage.mockResolvedValueOnce(
      createStreamResponse(['data: {"type":"error","message":"今日调用配额已用尽"}\n'])
    )

    const onErrorWithMsg = vi.fn()
    await requestStream({
      sessionId: 'session-err-1',
      content: '继续提问',
      onError: onErrorWithMsg
    })

    expect(onErrorWithMsg).toHaveBeenCalledTimes(1)
    expect(onErrorWithMsg.mock.calls[0][0]).toBeInstanceOf(Error)
    expect(onErrorWithMsg.mock.calls[0][0].message).toBe('今日调用配额已用尽')

    sendChatMessage.mockResolvedValueOnce(
      createStreamResponse(['data: {"type":"error"}\n'])
    )

    const onErrorDefault = vi.fn()
    await requestStream({
      sessionId: 'session-err-2',
      content: '再次提问',
      onError: onErrorDefault
    })

    expect(onErrorDefault).toHaveBeenCalledTimes(1)
    expect(onErrorDefault.mock.calls[0][0]).toBeInstanceOf(Error)
    expect(onErrorDefault.mock.calls[0][0].message).toBe('未知错误')
  })

  it('非 2xx 响应与请求异常触发 onError 且不调用 onStart', async () => {
    sendChatMessage.mockResolvedValueOnce({ ok: false, status: 500 })

    const onStart = vi.fn()
    const onIntent = vi.fn()
    const onToken = vi.fn()
    const onEnd = vi.fn()
    const onError = vi.fn()

    await requestStream({
      sessionId: 'session-500',
      content: '触发服务端错误',
      onStart,
      onIntent,
      onToken,
      onEnd,
      onError
    })

    expect(onStart).not.toHaveBeenCalled()
    expect(onIntent).not.toHaveBeenCalled()
    expect(onToken).not.toHaveBeenCalled()
    expect(onEnd).not.toHaveBeenCalled()
    expect(onError).toHaveBeenCalledTimes(1)
    expect(onError.mock.calls[0][0]).toBeInstanceOf(Error)
    expect(onError.mock.calls[0][0].message).toBe('请求失败: 500')

    sendChatMessage.mockResolvedValueOnce({ ok: false, status: 403 })
    const onError403 = vi.fn()
    await requestStream({
      sessionId: 'session-403',
      content: '触发无权限错误',
      onStart,
      onError: onError403
    })

    expect(onStart).not.toHaveBeenCalled()
    expect(onError403).toHaveBeenCalledTimes(1)
    expect(onError403.mock.calls[0][0].message).toBe('请求失败: 403')

    const networkErr = new Error('Failed to fetch')
    sendChatMessage.mockRejectedValueOnce(networkErr)
    const onErrorNet = vi.fn()
    await requestStream({
      sessionId: 'session-net',
      content: '触发网络异常',
      onStart,
      onError: onErrorNet
    })

    expect(onStart).not.toHaveBeenCalled()
    expect(onErrorNet).toHaveBeenCalledTimes(1)
    expect(onErrorNet).toHaveBeenCalledWith(networkErr)
  })

  it('HTTP 401 与 403 响应附带鉴权语义元数据，JSON 401/403 响应体在流开始前即拦截', async () => {
    sendChatMessage.mockResolvedValueOnce({ ok: false, status: 401 })
    const onStart = vi.fn()
    const onError401 = vi.fn()
    await requestStream({
      sessionId: 'session-401',
      content: '触发登录过期',
      onStart,
      onError: onError401
    })

    expect(onStart).not.toHaveBeenCalled()
    expect(onError401).toHaveBeenCalledTimes(1)
    const err401 = onError401.mock.calls[0][0]
    expect(err401).toBeInstanceOf(Error)
    expect(err401.status).toBe(401)
    expect(err401.authError).toBe(true)
    expect(err401.reason).toBe('UNAUTHORIZED')
    expect(err401.userMessage).toContain('登录')

    sendChatMessage.mockResolvedValueOnce({ ok: false, status: 403 })
    const onError403 = vi.fn()
    await requestStream({
      sessionId: 'session-403-meta',
      content: '触发无权语义',
      onStart,
      onError: onError403
    })

    const err403 = onError403.mock.calls[0][0]
    expect(err403.status).toBe(403)
    expect(err403.authError).toBe(true)
    expect(err403.reason).toBe('FORBIDDEN')
    expect(err403.userMessage).toContain('权限')

    sendChatMessage.mockResolvedValueOnce({
      ok: true,
      status: 200,
      headers: { get: () => 'application/json;charset=UTF-8' },
      json: vi.fn().mockResolvedValue({ code: 403, msg: '没有权限，请联系管理员授权' })
    })
    const onErrorJson403 = vi.fn()
    await requestStream({
      sessionId: 'session-json-403',
      content: '触发若依 JSON 403',
      onStart,
      onError: onErrorJson403
    })

    expect(onStart).not.toHaveBeenCalled()
    expect(onErrorJson403).toHaveBeenCalledTimes(1)
    expect(onErrorJson403.mock.calls[0][0].status).toBe(403)
    expect(onErrorJson403.mock.calls[0][0].userMessage).toBe('没有权限，请联系管理员授权')
  })
})
