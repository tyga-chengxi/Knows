import request from '@/utils/request'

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

/** SSE 流式发送消息（返回 fetch Response，由调用方处理流） */
export function sendChatMessage(sessionId, content) {
  const token = localStorage.getItem('token') || sessionStorage.getItem('token') || ''
  return fetch('/dev-api/knows/chat/send', {
    method: 'post',
    headers: {
      'Content-Type': 'application/json',
      'Authorization': 'Bearer ' + token
    },
    body: JSON.stringify({ sessionId, content })
  })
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
