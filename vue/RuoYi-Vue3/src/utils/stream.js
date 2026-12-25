import { sendChatMessage } from '@/api/knows/chat'

function createStreamAuthError(status, serverMessage) {
  if (status === 401) {
    const msg = serverMessage || '登录状态已过期，请重新登录'
    const err = new Error(msg)
    err.status = 401
    err.code = 401
    err.authError = true
    err.reason = 'UNAUTHORIZED'
    err.userMessage = msg
    return err
  }
  if (status === 403) {
    const err = new Error('请求失败: 403')
    err.status = 403
    err.code = 403
    err.authError = true
    err.reason = 'FORBIDDEN'
    err.userMessage = serverMessage || '没有权限执行该操作，请联系管理员授权'
    return err
  }
  const err = new Error('请求失败: ' + status)
  err.status = status
  return err
}

function createAbortError() {
  const err = new Error('请求已取消')
  err.name = 'AbortError'
  err.code = 'ABORT_ERR'
  return err
}

/** 让 fetch / reader.read 等异步步骤在 AbortController 触发时立即以取消错误结束 */
function withAbort(promise, controller) {
  if (!controller) return promise
  const signal = controller.signal
  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(createAbortError())
      return
    }
    let settled = false
    const onAbort = () => {
      if (settled) return
      settled = true
      signal.removeEventListener('abort', onAbort)
      reject(createAbortError())
    }
    signal.addEventListener('abort', onAbort, { once: true })
    Promise.resolve(promise).then(
      (value) => {
        if (settled) return
        settled = true
        signal.removeEventListener('abort', onAbort)
        resolve(value)
      },
      (error) => {
        if (settled) return
        settled = true
        signal.removeEventListener('abort', onAbort)
        reject(error)
      }
    )
  })
}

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
 * @param {Function} [params.onSettled] - 任意终态（完成/错误/取消/超时）结算回调，仅调用一次
 * @param {AbortSignal} [params.signal] - 外部取消信号（传入后启用 AbortController 与默认超时）
 * @param {number} [params.timeoutMs] - 超时毫秒数（传入 signal 或 timeoutMs 时启用取消能力）
 */
export async function requestStream({
  sessionId,
  content,
  onStart,
  onIntent,
  onToken,
  onEnd,
  onError,
  onSettled,
  signal,
  timeoutMs
}) {
  const enableAbort = signal !== undefined || timeoutMs !== undefined
  let controller = null
  let timer = null
  let timedOut = false
  let abortHandler = null

  const cleanup = () => {
    if (timer) {
      clearTimeout(timer)
      timer = null
    }
    if (signal && abortHandler) {
      signal.removeEventListener('abort', abortHandler)
      abortHandler = null
    }
  }

  try {
    if (enableAbort) {
      controller = new AbortController()
      if (signal) {
        if (signal.aborted) {
          controller.abort()
        } else {
          abortHandler = () => controller.abort()
          signal.addEventListener('abort', abortHandler, { once: true })
        }
      }
      const effectiveTimeout = timeoutMs === undefined ? (signal ? 120000 : 0) : timeoutMs
      if (effectiveTimeout > 0) {
        timer = setTimeout(() => {
          timedOut = true
          controller.abort()
        }, effectiveTimeout)
      }
    }

    if (signal?.aborted) {
      throw createAbortError()
    }

    // 旧的两参调用保持原样（不带第三参 signal），新调用启用取消/超时才传入 signal
    const response = await withAbort(
      enableAbort
        ? sendChatMessage(sessionId, content, controller.signal)
        : sendChatMessage(sessionId, content),
      controller
    )
    if (!response.ok) {
      throw createStreamAuthError(response.status)
    }

    const contentType = response.headers?.get?.('content-type') || ''
    if (contentType.toLowerCase().includes('application/json') && typeof response.json === 'function') {
      const payload = await withAbort(response.json().catch(() => null), controller)
      const code = payload?.code
      // HTTP 200 但响应体为 JSON：非 200 业务码统一走错误分支（401/403 保留鉴权元数据）
      if (!payload || code === undefined || code === null || Number(code) !== 200) {
        const status = code !== undefined && code !== null
          ? Number(code)
          : (response.status || 500)
        const err = createStreamAuthError(Number.isFinite(status) ? status : 500, payload?.msg)
        if (!err.userMessage) err.userMessage = payload?.msg || err.message
        throw err
      }
      const err = createStreamAuthError(500, payload?.msg)
      err.userMessage = payload?.msg || '响应格式异常'
      err.message = err.userMessage
      throw err
    }

    if (!response.body || typeof response.body.getReader !== 'function') {
      throw new Error('响应流不可用')
    }

    const reader = response.body.getReader()
    const decoder = new TextDecoder()
    let buffer = ''
    let terminated = false

    const dispatchLine = (rawLine) => {
      const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine
      if (!line.startsWith('data:')) return false
      const data = line.slice(5).trim()
      if (!data) return false
      let parsed
      try {
        parsed = JSON.parse(data)
      } catch (e) {
        return false
      }
      switch (parsed.type) {
        case 'intent':
          // 意图识别结果（在正文之前下发）：用于渲染意图徽标与分支提示
          onIntent && onIntent(parsed)
          return false
        case 'delta':
          onToken && onToken(parsed.content || '')
          return false
        case 'done':
          onEnd && onEnd(parsed)
          return true
        case 'error':
          onError && onError(new Error(parsed.message || '未知错误'))
          return true
        case 'ping':
          // 心跳：仅用于保活长连接，无业务语义
          return false
        default:
          return false
      }
    }

    onStart && onStart()

    while (!terminated) {
      const { done, value } = await withAbort(reader.read(), controller)
      if (done) break

      buffer += decoder.decode(value, { stream: true })
      const lines = buffer.split('\n')
      // 最后一个可能是部分行，留在 buffer 中
      buffer = lines.pop() || ''
      for (const line of lines) {
        if (dispatchLine(line)) {
          terminated = true
          break
        }
      }
    }

    if (!terminated) {
      // 刷新解码器并处理流结束时的残余 buffer（补 delta / error，其余事件保持容错）
      buffer += decoder.decode()
      const lines = buffer.split('\n')
      const rest = lines.pop() || ''
      for (const line of lines) {
        if (dispatchLine(line)) {
          terminated = true
          break
        }
      }
      if (!terminated && rest.trim()) {
        dispatchLine(rest)
      }
    }
  } catch (error) {
    let finalError = error
    if (timedOut) {
      finalError = new Error('请求超时，请稍后重试')
      finalError.name = 'TimeoutError'
      finalError.code = 'ETIMEDOUT'
      finalError.userMessage = '请求超时，请稍后重试'
    } else if (signal?.aborted || error?.name === 'AbortError') {
      finalError = createAbortError()
    }
    onError && onError(finalError)
  } finally {
    cleanup()
    onSettled && onSettled()
  }
}
