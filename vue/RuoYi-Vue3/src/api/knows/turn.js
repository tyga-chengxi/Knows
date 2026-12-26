import { API_ENDPOINTS, buildApiPath } from '@knows/contracts/api-paths'
import { validateTurnEventsResponse } from '@knows/contracts/validators'
import { knowsRequest } from '@/knows-core/httpClient'
import {
  submitTurn as coreSubmitTurn,
  subscribeTurnEvents as coreSubscribeTurnEvents,
  cancelTurn as coreCancelTurn,
  getTurnSnapshot as coreGetTurnSnapshot,
} from '@/knows-core/turnClient'

/** 提交新对话回合（POST /knows/sessions/{sessionId}/turns） */
export function submitTurn(sessionId, content, options = {}) {
  return coreSubmitTurn(sessionId, content, options)
}

/** 订阅可续传回合事件流（GET /knows/turns/{turnId}/events） */
export function subscribeTurnEvents(turnId, options = {}) {
  return coreSubscribeTurnEvents(turnId, options)
}

/** 增量轮询回合事件（GET /knows/turns/{turnId}/events?mode=poll） */
export function pollTurnEvents(turnId, { afterSeq = 0, limit = 50, signal } = {}) {
  return knowsRequest({
    url: buildApiPath(API_ENDPOINTS.streamOrPollTurnEvents.path, { turnId }),
    method: API_ENDPOINTS.streamOrPollTurnEvents.method,
    query: { mode: 'poll', afterSeq, limit },
    signal,
    validator: validateTurnEventsResponse,
  })
}

/** 显式协作取消回合（POST /knows/turns/{turnId}/cancel） */
export function cancelTurn(turnId, options = {}) {
  return coreCancelTurn(turnId, options)
}

/** 获取回合当前快照（GET /knows/turns/{turnId}） */
export function getTurnSnapshot(turnId, options = {}) {
  return coreGetTurnSnapshot(turnId, options)
}
