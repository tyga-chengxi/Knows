import { describe, it, expect, beforeEach, vi } from 'vitest'
import { ContractViolationError } from '@knows/contracts'
import { parseSseFrame, subscribeTurnEvents } from '@/knows-core/turnClient'
import { resetAuthSessionForTest, setSession } from '@/knows-core/authSession'

function streamResponse(chunks, { dropAfter = false } = {}) {
  const encoder = new TextEncoder()
  let index = 0
  const stream = new ReadableStream({
    pull(controller) {
      if (index < chunks.length) {
        controller.enqueue(encoder.encode(chunks[index++]))
      } else if (dropAfter) {
        controller.error(new TypeError('network connection lost'))
      } else {
        controller.close()
      }
    },
  })
  return new Response(stream, {
    status: 200,
    headers: { 'content-type': 'text/event-stream;charset=utf-8' },
  })
}

describe('M3 knows-core turnClient 帧解析、断线续传去重与心跳', () => {
  beforeEach(() => {
    resetAuthSessionForTest()
    setSession({ accessToken: 'tok-1', sessionId: 'sid-1', clientType: 'web' }, { broadcast: false })
  })

  it('parseSseFrame 支持标准事件帧、15s 具名 heartbeat 帧并拒绝非法 JSON', () => {
    const delta = parseSseFrame(
      'id: 2\nevent: delta\ndata: {"turnId":9,"seq":2,"schemaVersion":1,"type":"delta","payload":{"content":"你好"},"timestampMs":1700000000000}',
      9
    )
    expect(delta.seq).toBe(2)
    expect(delta.payload.content).toBe('你好')

    const hb = parseSseFrame('event: heartbeat\ndata: {"serverTime":1700000001000,"lastSeq":2}', 9, 2)
    expect(hb.type).toBe('heartbeat')
    expect(hb.payload.lastSeq).toBe(2)

    expect(() => parseSseFrame('event: delta\ndata: {broken-json', 9)).toThrow(ContractViolationError)
  })

  it('断线后携带 afterSeq 与 Last-Event-ID 自动续传，按 (turnId, seq) 去重且正文零缺漏', async () => {
    const calls = []
    const fetchMock = vi.fn(async (url, init) => {
      calls.push({ url, lastEventId: init.headers['Last-Event-ID'] || '' })
      if (calls.length === 1) {
        return streamResponse(
          [
            'id: 1\nevent: turn.started\ndata: {"turnId":7,"seq":1,"schemaVersion":1,"type":"turn.started","payload":{},"timestampMs":1}\n\n',
            'event: heartbeat\ndata: {"serverTime":2,"lastSeq":1}\n\n',
            'id: 2\nevent: delta\ndata: {"turnId":7,"seq":2,"schemaVersion":1,"type":"delta","payload":{"content":"第一段"},"timestampMs":3}\n\n',
          ],
          { dropAfter: true }
        )
      }
      // 重连时故意重发一次 seq=2 验证客户端去重，再发 seq=3 与 seq=4 done
      return streamResponse([
        'id: 2\nevent: delta\ndata: {"turnId":7,"seq":2,"schemaVersion":1,"type":"delta","payload":{"content":"第一段"},"timestampMs":3}\n\n',
        'id: 3\nevent: delta\ndata: {"turnId":7,"seq":3,"schemaVersion":1,"type":"delta","payload":{"content":"第二段"},"timestampMs":4}\n\n',
        'id: 4\nevent: done\ndata: {"turnId":7,"seq":4,"schemaVersion":1,"type":"done","payload":{"status":"SUCCEEDED","recordId":99},"timestampMs":5}\n\n',
      ])
    })

    const received = []
    const reconnects = []
    const heartbeats = []
    const res = await subscribeTurnEvents(7, {
      baseURL: 'http://unit.test',
      fetchImpl: fetchMock,
      baseBackoffMs: 5,
      maxBackoffMs: 20,
      heartbeatTimeoutMs: 5000,
      onEvent: (env) => received.push(env),
      onReconnect: (info) => reconnects.push(info),
      onHeartbeat: (hb) => heartbeats.push(hb),
    })

    expect(res.terminated).toBe(true)
    expect(calls).toHaveLength(2)
    expect(calls[1].url).toContain('afterSeq=2')
    expect(calls[1].lastEventId).toBe('2')
    expect(reconnects).toHaveLength(1)
    expect(heartbeats).toHaveLength(1)

    const text = received
      .filter((e) => e.type === 'delta')
      .map((e) => e.payload.content)
      .join('')
    expect(text).toBe('第一段第二段')
    expect(received.filter((e) => e.type === 'done')).toHaveLength(1)
  })
})
