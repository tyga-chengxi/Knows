import { describe, it, expect, vi } from 'vitest'

vi.mock('@/api/knows/chat', () => ({
  getChatHistory: vi.fn(async () => ({ data: { messages: [] } })),
}))

import { useChatTurn, CHAT_TURN_STATES } from '@/views/knows/chat/useChatTurn'

describe('M3 views/knows/chat/useChatTurn 完整 8 态状态机', () => {
  it('初始态无假默认值，加载历史后准确反映归档只读状态', async () => {
    const chat = useChatTurn({
      sessionId: 's-arch-1',
      historyApi: vi.fn(async () => ({
        data: {
          interviewerName: 'Java 架构师',
          difficultyLevel: 3,
          pressureMode: '0',
          status: 2,
          messages: [{ sender: 'u', content: '历史提问' }],
        },
      })),
    })

    // 加载前绝不出现旧版硬编码假默认值（资深后端开发 / 4 / 1）
    expect(chat.sessionMeta.value.roleName).toBe('')
    expect(chat.sessionMeta.value.difficultyLevel).toBeNull()
    expect(chat.sessionMeta.value.pressureMode).toBe('')

    await chat.loadHistory('s-arch-1')
    expect(chat.sessionMeta.value.roleName).toBe('Java 架构师')
    expect(chat.archived.value).toBe(true)
    expect(chat.ended.value).toBe(true)
    expect(chat.canInteract.value).toBe(false)
    expect(await chat.sendMessage('归档会话不可发送')).toBe(false)
  })

  it('完整流转 idle → submitting → streaming → reconnecting → completed 并防双击重投', async () => {
    const observedStates = []
    let releaseStream
    const streamBarrier = new Promise((r) => { releaseStream = r })

    const submitTurn = vi.fn(async () => {
      observedStates.push(chat.turnState.value)
      return { turnId: 101, status: 'QUEUED' }
    })
    const subscribeTurnEvents = vi.fn(async (turnId, opts) => {
      opts.onEvent({ turnId, seq: 1, type: 'turn.started', payload: {} })
      observedStates.push(chat.turnState.value)
      opts.onReconnect({ attempt: 1, afterSeq: 1 })
      observedStates.push(chat.turnState.value)
      opts.onHeartbeat({ lastSeq: 1 })
      opts.onEvent({ turnId, seq: 2, type: 'citation', payload: { citations: [{ title: 'MVCC' }] } })
      opts.onEvent({ turnId, seq: 3, type: 'delta', payload: { content: '核心原理回答' } })
      await streamBarrier
      opts.onEvent({ turnId, seq: 4, type: 'done', payload: { status: 'SUCCEEDED', recordId: 50 } })
    })

    const chat = useChatTurn({
      sessionId: 's-1',
      turnApi: { submitTurn, subscribeTurnEvents, cancelTurn: vi.fn(), getTurnSnapshot: vi.fn() },
    })

    const sendPromise = chat.sendMessage('解释 MVCC')
    // 流式期间双击发送必须被防重拦截
    expect(await chat.sendMessage('重复点击')).toBe(false)
    releaseStream()
    expect(await sendPromise).toBe(true)

    expect(observedStates).toEqual([
      CHAT_TURN_STATES.SUBMITTING,
      CHAT_TURN_STATES.STREAMING,
      CHAT_TURN_STATES.RECONNECTING,
    ])
    expect(chat.turnState.value).toBe(CHAT_TURN_STATES.COMPLETED)
    expect(submitTurn).toHaveBeenCalledTimes(1)
    expect(chat.messages.value).toHaveLength(2)
    expect(chat.messages.value[1].content).toBe('核心原理回答')
    expect(chat.messages.value[1].citations).toHaveLength(1)
  })

  it('显式停止生成进入 cancelled；失败保留 retryOfTurnId 支持重试；409/429 映射冲突与限流态', async () => {
    const cancelTurn = vi.fn(async () => ({ events: [] }))
    const submitTurn = vi.fn()
      .mockResolvedValueOnce({ turnId: 201, status: 'QUEUED' })
      .mockRejectedValueOnce({ code: 'TURN_CONFLICT', httpStatus: 409, message: '并发冲突' })
      .mockRejectedValueOnce({ code: 'AI_BUDGET_EXCEEDED', httpStatus: 429, message: '平台预算上限' })
      .mockResolvedValueOnce({ turnId: 202, status: 'QUEUED' })

    const subscribeTurnEvents = vi.fn()
      .mockImplementationOnce(async (_turnId, opts) => {
        opts.onEvent({ turnId: 201, seq: 1, type: 'delta', payload: { content: '一半内容' } })
        await new Promise((_, reject) => {
          opts.signal.addEventListener('abort', () => {
            const e = new Error('aborted')
            e.name = 'AbortError'
            reject(e)
          })
        })
      })
      .mockImplementationOnce(async (turnId, opts) => {
        opts.onEvent({ turnId, seq: 1, type: 'delta', payload: { content: '重试成功回答' } })
        opts.onEvent({ turnId, seq: 2, type: 'done', payload: { status: 'SUCCEEDED' } })
      })

    const chat = useChatTurn({
      sessionId: 's-2',
      turnApi: { submitTurn, subscribeTurnEvents, cancelTurn, getTurnSnapshot: vi.fn() },
    })

    // 1) 流式期主动停止
    const p1 = chat.sendMessage('第一问')
    await new Promise((r) => setTimeout(r, 10))
    await chat.stopGeneration()
    await p1
    expect(cancelTurn).toHaveBeenCalledWith(201)
    expect(chat.turnState.value).toBe(CHAT_TURN_STATES.CANCELLED)

    // 2) 409 冲突
    expect(await chat.sendMessage('冲突测试')).toBe(false)
    expect(chat.turnState.value).toBe(CHAT_TURN_STATES.CONFLICT)

    // 3) 429 限流并保留失败回合信息，随后重试成功
    expect(await chat.sendMessage('预算测试')).toBe(false)
    expect(chat.turnState.value).toBe(CHAT_TURN_STATES.RATE_LIMITED)
    expect(chat.failedTurn.value?.content).toBe('预算测试')

    expect(await chat.retryLastTurn()).toBe(true)
    expect(chat.turnState.value).toBe(CHAT_TURN_STATES.COMPLETED)
    expect(chat.messages.value.at(-1).content).toBe('重试成功回答')
  })
})
