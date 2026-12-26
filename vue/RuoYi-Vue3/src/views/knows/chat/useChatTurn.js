import { ref, computed } from 'vue'
import { ERROR_CODES } from '@knows/contracts/errors'
import { TURN_EVENT_TYPES } from '@knows/contracts/events'
import { normalizeKnowsError } from '@/knows-core/errorMapper'
import { generateIdempotencyKey } from '@/knows-core/httpClient'
import {
  submitTurn as defaultSubmitTurn,
  subscribeTurnEvents as defaultSubscribeTurnEvents,
  cancelTurn as defaultCancelTurn,
  getTurnSnapshot as defaultGetTurnSnapshot,
} from '@/api/knows/turn'
import { getChatHistory as defaultGetChatHistory } from '@/api/knows/chat'

export const CHAT_TURN_STATES = Object.freeze({
  IDLE: 'idle',
  SUBMITTING: 'submitting',
  STREAMING: 'streaming',
  RECONNECTING: 'reconnecting',
  COMPLETED: 'completed',
  FAILED: 'failed',
  CANCELLED: 'cancelled',
  CONFLICT: 'conflict',
  RATE_LIMITED: 'rate_limited',
})

const RATE_LIMIT_CODES = new Set([ERROR_CODES.QUOTA_EXCEEDED, ERROR_CODES.AI_BUDGET_EXCEEDED, ERROR_CODES.AI_CONCURRENCY_LIMITED])

function parseCitations(raw) {
  if (Array.isArray(raw)) return raw
  if (typeof raw === 'string' && raw.trim()) {
    try { const arr = JSON.parse(raw); return Array.isArray(arr) ? arr : [] } catch { return [] }
  }
  return []
}

function mapErrorToTurnState(err) {
  const mapped = normalizeKnowsError(err)
  if (mapped.code === ERROR_CODES.TURN_CONFLICT || mapped.httpStatus === 409) return CHAT_TURN_STATES.CONFLICT
  if (RATE_LIMIT_CODES.has(mapped.code) || mapped.httpStatus === 429) return CHAT_TURN_STATES.RATE_LIMITED
  if (mapped.code === ERROR_CODES.TURN_CANCELLED || mapped.httpStatus === 499) return CHAT_TURN_STATES.CANCELLED
  return CHAT_TURN_STATES.FAILED
}

/** 聊天页 M2 新回合有限状态机 composable（零 DOM 操作，可独立单测） */
export function useChatTurn(options = {}) {
  const turnApi = {
    submitTurn: options.turnApi?.submitTurn || defaultSubmitTurn,
    subscribeTurnEvents: options.turnApi?.subscribeTurnEvents || defaultSubscribeTurnEvents,
    cancelTurn: options.turnApi?.cancelTurn || defaultCancelTurn,
    getTurnSnapshot: options.turnApi?.getTurnSnapshot || defaultGetTurnSnapshot,
  }
  const fetchHistory = options.historyApi || defaultGetChatHistory

  const sessionId = ref(typeof options.sessionId === 'string' ? options.sessionId : (options.sessionId?.value || ''))
  const turnState = ref(CHAT_TURN_STATES.IDLE)
  const loadingHistory = ref(false)
  // 无假默认值：加载前保持空态，由视图展示骨架占位
  const sessionMeta = ref({ roleName: '', difficultyLevel: null, pressureMode: '', status: null })
  const messages = ref([])
  const ended = ref(false)
  const archived = ref(false)
  const activeTurnId = ref(null)
  const lastSeq = ref(0)
  const streamContent = ref('')
  const streamCitations = ref([])
  const reconnectInfo = ref(null)
  const lastError = ref(null)
  const failedTurn = ref(null)

  let activeController = null
  let pendingSubmit = null
  let activeContext = null

  const isBusy = computed(() =>
    turnState.value === CHAT_TURN_STATES.SUBMITTING
    || turnState.value === CHAT_TURN_STATES.STREAMING
    || turnState.value === CHAT_TURN_STATES.RECONNECTING
  )
  const canInteract = computed(() => Boolean(sessionId.value) && !ended.value && !archived.value && !isBusy.value)
  const notifyUpdate = () => options.onContentUpdate?.()
  const resetBuffers = () => { streamContent.value = ''; streamCitations.value = []; reconnectInfo.value = null }

  function pushAssistantMessage(extra = {}) {
    messages.value.push({ sender: 'a', content: streamContent.value, citations: [...streamCitations.value], createdAt: new Date().toISOString(), ...extra })
  }

  async function loadHistory(targetSid = sessionId.value) {
    if (!targetSid) return
    sessionId.value = targetSid
    loadingHistory.value = true
    try {
      const res = await fetchHistory(targetSid)
      const data = res && typeof res === 'object' && res.data !== undefined ? res.data : res
      if (!data || typeof data !== 'object') return
      const rawMessages = Array.isArray(data.messages) ? data.messages : []
      messages.value = rawMessages.map((m) => ({ ...m, citations: parseCitations(m.citations ?? m.citationsJson) }))
      const status = data.status !== undefined && data.status !== null ? Number(data.status) : 0
      sessionMeta.value = {
        roleName: data.interviewerName || data.careerName || '',
        difficultyLevel: data.difficultyLevel ?? null,
        pressureMode: data.pressureMode !== undefined && data.pressureMode !== null ? String(data.pressureMode) : '',
        status,
      }
      ended.value = status !== 0
      archived.value = status === 2
      notifyUpdate()
    } catch { /* 新会话无历史时保持空态 */ } finally {
      loadingHistory.value = false
    }
  }

  function recordFailure(err, { turnId = null, content = '' } = {}) {
    const mapped = normalizeKnowsError(err)
    turnState.value = mapErrorToTurnState(mapped)
    lastError.value = mapped
    failedTurn.value = { turnId, content, errorCode: mapped.code, errorMessage: mapped.userMessage, retryable: mapped.retryable }
    pushAssistantMessage({ failed: true, errorCode: mapped.code, errorMessage: mapped.userMessage, turnId, retryContent: content })
    activeTurnId.value = null; activeContext = null; resetBuffers()
    notifyUpdate()
    options.onTurnError?.(mapped)
  }

  async function subscribeToTurn(turnId, userMsg, content, startSeq = 0) {
    if (activeController) activeController.abort()
    const controller = new AbortController()
    activeController = controller
    const ctx = { turnId, userMsg, content, pendingScore: null }
    activeContext = ctx
    let handledTerminalError = false
    const resumeStreaming = () => {
      if (turnState.value === CHAT_TURN_STATES.RECONNECTING) { turnState.value = CHAT_TURN_STATES.STREAMING; reconnectInfo.value = null }
    }

    try {
      await turnApi.subscribeTurnEvents(turnId, {
        afterSeq: startSeq,
        signal: controller.signal,
        onOpen: resumeStreaming,
        onHeartbeat: resumeStreaming,
        onReconnect: (info) => { turnState.value = CHAT_TURN_STATES.RECONNECTING; reconnectInfo.value = info },
        onEvent: (env) => {
          if (env.seq > lastSeq.value) lastSeq.value = env.seq
          const p = env.payload || {}
          if (env.type === TURN_EVENT_TYPES.TURN_STARTED) {
            turnState.value = CHAT_TURN_STATES.STREAMING; reconnectInfo.value = null
          } else if (env.type === TURN_EVENT_TYPES.INTENT) {
            if (ctx.userMsg) ctx.userMsg.intent = p.intent || ''
            notifyUpdate()
          } else if (env.type === TURN_EVENT_TYPES.CITATION) {
            streamCitations.value = parseCitations(p.citations); notifyUpdate()
          } else if (env.type === TURN_EVENT_TYPES.DELTA) {
            turnState.value = CHAT_TURN_STATES.STREAMING; reconnectInfo.value = null
            streamContent.value += String(p.content || ''); notifyUpdate()
          } else if (env.type === TURN_EVENT_TYPES.SCORE) {
            ctx.pendingScore = { questionScore: p.questionScore ?? null, suggestion: p.suggestion || '' }
          } else if (env.type === TURN_EVENT_TYPES.DONE) {
            if (p.cancelled || p.status === 'CANCELLED') {
              if (streamContent.value.trim()) pushAssistantMessage({ turnId })
              turnState.value = CHAT_TURN_STATES.CANCELLED
            } else if (p.ended) {
              ended.value = true; turnState.value = CHAT_TURN_STATES.COMPLETED; options.onSessionEnded?.(p)
            } else {
              if (streamContent.value.trim()) {
                pushAssistantMessage({
                  questionScore: p.questionScore ?? ctx.pendingScore?.questionScore ?? null,
                  suggestion: p.suggestion ?? ctx.pendingScore?.suggestion ?? '',
                  turnId,
                })
              }
              turnState.value = CHAT_TURN_STATES.COMPLETED; failedTurn.value = null
            }
            activeTurnId.value = null; activeContext = null; resetBuffers(); notifyUpdate()
          } else if (env.type === TURN_EVENT_TYPES.ERROR) {
            handledTerminalError = true
            recordFailure({ code: p.code, message: p.message, traceId: p.traceId }, { turnId, content })
          }
        },
        onError: () => {},
      })
    } catch (err) {
      if (controller.signal.aborted || err?.name === 'AbortError') return
      if (!handledTerminalError) recordFailure(err, { turnId, content })
    } finally {
      if (activeController === controller) activeController = null
    }
  }

  /** 发送新消息（幂等防重 + 状态机流转） */
  async function sendMessage(rawContent, { retryOfTurnId = null, reuseUserMessage = false } = {}) {
    const content = String(rawContent || '').trim()
    if (!content || !sessionId.value || ended.value || archived.value || isBusy.value) return false

    const idempotencyKey = (pendingSubmit && pendingSubmit.content === content && !retryOfTurnId)
      ? pendingSubmit.idempotencyKey
      : generateIdempotencyKey('turn')
    pendingSubmit = { content, idempotencyKey }

    let userMsg = null
    if (!reuseUserMessage) {
      messages.value.push({ sender: 'u', content, intent: '', createdAt: new Date().toISOString() })
      userMsg = messages.value[messages.value.length - 1]
    } else {
      for (let i = messages.value.length - 1; i >= 0; i -= 1) {
        if (messages.value[i].sender === 'u') { userMsg = messages.value[i]; break }
      }
    }

    turnState.value = CHAT_TURN_STATES.SUBMITTING; lastError.value = null; resetBuffers(); notifyUpdate()
    const submitController = new AbortController()
    activeController = submitController
    try {
      const submitted = await turnApi.submitTurn(sessionId.value, content, { idempotencyKey, retryOfTurnId, signal: submitController.signal })
      pendingSubmit = null; activeTurnId.value = submitted.turnId; lastSeq.value = 0; turnState.value = CHAT_TURN_STATES.STREAMING
      await subscribeToTurn(submitted.turnId, userMsg, content, 0)
      return true
    } catch (err) {
      pendingSubmit = null
      if (submitController.signal.aborted || err?.name === 'AbortError') { turnState.value = CHAT_TURN_STATES.CANCELLED; return false }
      recordFailure(err, { turnId: retryOfTurnId, content })
      return false
    } finally {
      if (activeController === submitController) activeController = null
    }
  }

  async function stopGeneration() {
    const turnId = activeTurnId.value
    if (activeController) { activeController.abort(); activeController = null }
    if (turnId) { try { await turnApi.cancelTurn(turnId) } catch { /* 服务端已终态时忽略 */ } }
    if (streamContent.value.trim()) pushAssistantMessage({ turnId })
    activeTurnId.value = null; activeContext = null; pendingSubmit = null; resetBuffers()
    turnState.value = CHAT_TURN_STATES.CANCELLED
    notifyUpdate()
  }

  async function retryLastTurn(targetMsg = null) {
    if (isBusy.value || ended.value || archived.value) return false
    const content = targetMsg?.retryContent || failedTurn.value?.content || ''
    const retryOfTurnId = targetMsg?.turnId ?? failedTurn.value?.turnId ?? null
    if (!content) return false
    if (targetMsg) {
      const idx = messages.value.indexOf(targetMsg)
      if (idx !== -1) messages.value.splice(idx, 1)
    }
    failedTurn.value = null
    return sendMessage(content, { retryOfTurnId, reuseUserMessage: true })
  }

  function reconnectNow() {
    if (turnState.value !== CHAT_TURN_STATES.RECONNECTING || !activeContext) return
    subscribeToTurn(activeContext.turnId, activeContext.userMsg, activeContext.content, lastSeq.value)
  }

  async function recoverTurn(turnId) {
    if (!turnId) return null
    const snap = await turnApi.getTurnSnapshot(turnId)
    if (snap.status === 'QUEUED' || snap.status === 'RUNNING') {
      activeTurnId.value = snap.turnId; turnState.value = CHAT_TURN_STATES.STREAMING
      await subscribeToTurn(snap.turnId, null, '', 0)
    } else if (snap.status === 'SUCCEEDED' && snap.assistantContent) {
      turnState.value = CHAT_TURN_STATES.COMPLETED
    }
    return snap
  }

  function dispose() {
    if (activeController) { activeController.abort(); activeController = null }
  }

  return {
    sessionId, turnState, loadingHistory, sessionMeta, messages, ended, archived,
    activeTurnId, lastSeq, streamContent, streamCitations, reconnectInfo, lastError, failedTurn,
    isBusy, canInteract,
    loadHistory, sendMessage, stopGeneration, retryLastTurn, reconnectNow, recoverTurn, dispose,
  }
}
