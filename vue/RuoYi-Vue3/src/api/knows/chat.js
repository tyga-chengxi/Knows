import request from '@/utils/request'
import { getToken } from '@/utils/auth'

/** 创建面试会话 */
export function createSession(roleId) {
  return request({
    url: '/knows/session/create',
    method: 'post',
    data: { roleId }
  })
}

/** 获取会话历史消息 */
export function getChatHistory(sessionId) {
  return request({
    url: '/knows/chat/history/' + sessionId,
    method: 'get'
  })
}

/** SSE 流式发送消息（返回 fetch Response，由调用方处理流）；signal 可选用于取消在途请求 */
export function sendChatMessage(sessionId, content, signal) {
  // base 前缀必须走 VITE_APP_BASE_API（dev=/dev-api，prod=/prod-api），禁止硬编码
  const baseURL = import.meta.env.VITE_APP_BASE_API
  const options = {
    method: 'post',
    headers: {
      'Content-Type': 'application/json',
      // 若依 token 存在 Cookie（Admin-Token），必须用 getToken() 读取，不能读 localStorage
      'Authorization': 'Bearer ' + getToken()
    },
    body: JSON.stringify({ sessionId, content })
  }
  if (signal) options.signal = signal
  return fetch(baseURL + '/knows/chat/send', options)
}

/** 清空上下文 */
export function clearChatContext(data) {
  return request({
    url: '/knows/chat/clear',
    method: 'post',
    data: data  // { sessionId, mode: 'all' | 'recent', keepRounds: 5 }
  })
}

/** 结束会话 */
export function endSession(sessionId) {
  return request({
    url: '/knows/session/end/' + sessionId,
    method: 'post'
  })
}
