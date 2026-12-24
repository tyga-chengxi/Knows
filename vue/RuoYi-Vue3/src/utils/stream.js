import { sendChatMessage } from '@/api/knows/chat'

/**
 * SSE 流式请求处理器
 * 使用 fetch + ReadableStream 处理 POST SSE 流
 *
 * @param {Object} params
 * @param {string} params.sessionId - 会话ID
 * @param {string} params.content - 用户消息
 * @param {Function} params.onStart - 流开始回调
 * @param {Function} params.onIntent - 意图识别回调 (intent: object) 在正文 delta 之前到达
 * @param {Function} params.onToken - 每个 token 回调 (token: string)
 * @param {Function} params.onEnd - 流结束回调 (result: object)
 * @param {Function} params.onError - 错误回调 (error: Error)
 */
export async function requestStream({ sessionId, content, onStart, onIntent, onToken, onEnd, onError }) {
  try {
    const response = await sendChatMessage(sessionId, content)
    if (!response.ok) {
      throw new Error('请求失败: ' + response.status)
    }

    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    let buffer = ''

    onStart && onStart()

    while (true) {
      const { done, value } = await reader.read()
      if (done) break

      buffer += decoder.decode(value, { stream: true })
      const lines = buffer.split('\n')
      // 最后一个可能是部分行，留在 buffer 中
      buffer = lines.pop() || ''

      for (const line of lines) {
        if (!line.startsWith('data:')) continue
        const data = line.slice(5).trim()
        if (!data) continue

        try {
          const parsed = JSON.parse(data)
          switch (parsed.type) {
            case 'intent':
              // 意图识别结果（在正文之前下发）：用于渲染意图徽标与分支提示
              onIntent && onIntent(parsed)
              break
            case 'delta':
              onToken && onToken(parsed.content || '')
              break
            case 'done':
              onEnd && onEnd(parsed)
              break
            case 'error':
              onError && onError(new Error(parsed.message || '未知错误'))
              break
            case 'ping':
              // 心跳：仅用于保活长连接，无业务语义
              break
          }
        } catch (e) {
          // 单条解析失败不影响后续
        }
      }
    }

    // 处理 buffer 中剩余内容
    if (buffer.trim()) {
      try {
        const parsed = JSON.parse(buffer.replace(/^data:/, '').trim())
        if (parsed.type === 'intent') {
          onIntent && onIntent(parsed)
        } else if (parsed.type === 'done') {
          onEnd && onEnd(parsed)
        }
      } catch (e) { /* ignore */ }
    }
  } catch (error) {
    onError && onError(error)
  }
}
