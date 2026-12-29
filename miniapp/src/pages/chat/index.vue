<template>
  <view class="knows-page chat-page">
    <view class="chat-top">
      <view class="chat-top__row">
        <view class="chat-top__left">
          <text class="chat-title">{{ careerName || '模拟面试' }}</text>
          <text class="chat-subtitle">AI 面试官会根据你的回答继续追问</text>
        </view>
        <view :class="['status-pill', statusPillClass]">
          <view v-if="isActivePhase" class="status-dot" />
          <text class="status-pill__text">{{ statusLabel }}</text>
        </view>
      </view>
    </view>

    <scroll-view
      class="chat-messages"
      scroll-y
      :scroll-into-view="scrollIntoView"
      :scroll-with-animation="!reduceMotion"
      :enhanced="true"
      :show-scrollbar="false"
    >
      <view class="chat-messages__inner">
        <view v-if="loadingHistory" class="history-loading">
          <view class="knows-skeleton history-skeleton" />
          <view class="knows-skeleton history-skeleton history-skeleton--short" />
        </view>

        <view v-else-if="messages.length === 0" class="empty-chat">
          <view class="empty-chat__icon">
            <KnowsIcon name="interviewer" :size="72" color="#145E63" />
          </view>
          <text class="empty-chat__title">准备开始</text>
          <text class="empty-chat__desc">输入你的回答，面试官会继续提问。</text>
        </view>

        <view
          v-for="msg in messages"
          :id="`msg-${msg.id}`"
          :key="msg.id"
          :class="['bubble-row', msg.role === 'user' ? 'bubble-row--user' : 'bubble-row--ai']"
        >
          <view v-if="msg.role === 'assistant'" class="bubble-avatar">
            <KnowsIcon name="interviewer" :size="32" color="#145E63" />
          </view>
          <view :class="['bubble', msg.role === 'user' ? 'bubble--user' : 'bubble--ai']">
            <text class="bubble__role">{{ msg.role === 'user' ? '我' : 'AI 面试官' }}</text>
            <text class="bubble__text">{{ msg.content || (msg.status === 'streaming' ? '正在思考…' : '') }}</text>
            <text v-if="msg.status === 'failed'" class="bubble__meta bubble__meta--danger">生成中断，可点击重试</text>
            <text v-else-if="msg.status === 'cancelled'" class="bubble__meta">已停止本轮回答</text>
          </view>
        </view>

        <view v-if="conflictTurnId" class="notice-card">
          <text class="notice-card__title">上一条回答还在进行中</text>
          <text class="notice-card__desc">你可以继续恢复接收，或取消本轮后重新发送。</text>
          <view class="notice-card__actions">
            <button class="knows-btn knows-btn--primary notice-btn" @tap="recoverConflict">恢复接收</button>
            <button class="knows-btn knows-btn--secondary notice-btn" @tap="cancelConflict">取消本轮</button>
          </view>
        </view>

        <view v-if="showReconnectBar" class="notice-card notice-card--warn">
          <text class="notice-card__title">连接不稳定，正在重试</text>
          <text class="notice-card__desc">{{ reconnectHint }}</text>
          <view class="notice-card__actions">
            <button class="knows-btn knows-btn--secondary notice-btn" @tap="retryNow">立即重试</button>
          </view>
        </view>

        <view id="msg-bottom" class="bottom-anchor" />
      </view>
    </scroll-view>

    <view class="chat-input-bar knows-safe-bottom">
      <view class="input-wrap">
        <textarea
          class="chat-input"
          v-model="draft"
          placeholder="输入你的回答…"
          :maxlength="2000"
          :auto-height="true"
          :show-confirm-bar="false"
          :cursor-spacing="20"
          :disabled="sending"
          @confirm="onSend"
        />
      </view>
      <button
        class="knows-btn knows-btn--primary send-btn"
        :disabled="!canSend"
        :loading="sending && phase === 'submitting'"
        @tap="onSend"
      >
        <text class="send-btn__text">{{ sendLabel }}</text>
      </button>
    </view>
  </view>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onHide, onShow, onUnload } from '@dcloudio/uni-app'
import KnowsIcon from '../../components/KnowsIcon/KnowsIcon.vue'
import { http } from '../../services/http'
import { mapApiError } from '../../utils/error-map'
import { submitTurn, cancelTurn, pollTurnEvents, TurnConflictError, type TurnEventEnvelope } from '../../services/turn'
import { createTurnPollingController, type TurnPhase, type TurnPollingSnapshot } from '../../composables/useTurnPolling'

type MsgRole = 'user' | 'assistant'
type MsgStatus = 'pending' | 'streaming' | 'done' | 'failed' | 'cancelled'
type ChatMsg = { id: string; role: MsgRole; content: string; status?: MsgStatus; turnId?: number }

const sessionId = ref<number>(0)
const careerName = ref('')
const messages = ref<ChatMsg[]>([])
const draft = ref('')
const sending = ref(false)
const loadingHistory = ref(false)
const scrollIntoView = ref('')
const reduceMotion = ref(false)
const conflictTurnId = ref<number | null>(null)
const lastErrorMessage = ref('')

const phase = ref<TurnPhase>('idle')
const lastSeq = ref(0)
const activeTurnId = ref<number | null>(null)
const failureCount = ref(0)

let msgSeed = 0
function nextMsgId(prefix: string) { msgSeed += 1; return `${prefix}-${Date.now()}-${msgSeed}` }

const isActivePhase = computed(() => ['submitting', 'queued', 'running', 'streaming', 'reconnecting'].includes(phase.value))
const canSend = computed(() => {
  const text = draft.value.trim()
  return !!text && !sending.value && !isActivePhase.value && !conflictTurnId.value
})
const sendLabel = computed(() => {
  if (phase.value === 'submitting') return '发送中'
  if (isActivePhase.value) return '生成中'
  return '发送'
})
const statusLabel = computed(() => {
  switch (phase.value) {
    case 'submitting': return '发送中'
    case 'queued': return '排队中'
    case 'running': return '思考中'
    case 'streaming': return '生成中'
    case 'reconnecting': return '连接中断'
    case 'failed': return '生成失败'
    case 'cancelled': return '已取消'
    case 'completed': return '已完成'
    default: return '准备好'
  }
})
const statusPillClass = computed(() => {
  if (phase.value === 'reconnecting' || phase.value === 'failed') return 'status-pill--warn'
  if (isActivePhase.value) return 'status-pill--active'
  if (phase.value === 'completed') return 'status-pill--ok'
  return 'status-pill--idle'
})
const showReconnectBar = computed(() => phase.value === 'reconnecting' && !!activeTurnId.value)
const reconnectHint = computed(() => {
  if (!lastErrorMessage.value) return '系统会自动重试，也可以手动立即重试。'
  return `${lastErrorMessage.value}（将自动重试）`
})

function showToast(title: string) { uni.showToast({ title, icon: 'none', duration: 1800 }) }

function scrollToBottom() {
  scrollIntoView.value = ''
  setTimeout(() => { scrollIntoView.value = 'msg-bottom' }, 30)
}

function findOrCreateAssistantTurnMessage(turnId: number): ChatMsg {
  const existing = messages.value.find(m => m.role === 'assistant' && m.turnId === turnId)
  if (existing) return existing
  const msg: ChatMsg = { id: nextMsgId('ai'), role: 'assistant', content: '', status: 'streaming', turnId }
  messages.value.push(msg)
  return msg
}

function markAssistantDone(turnId: number, status: MsgStatus) {
  const msg = messages.value.find(m => m.role === 'assistant' && m.turnId === turnId)
  if (msg) msg.status = status
}

function applyDelta(turnId: number, text: string) {
  if (!text) return
  const msg = findOrCreateAssistantTurnMessage(turnId)
  msg.content += text
  msg.status = 'streaming'
  scrollToBottom()
}

const controller = createTurnPollingController({
  pollFn: (turnId, opts) => pollTurnEvents(turnId, opts),
  enableChunked: false, // default-off feature switch; polling is the main path
  onStateChange: (s: TurnPollingSnapshot) => {
    phase.value = s.phase
    lastSeq.value = s.lastSeq
    failureCount.value = s.failureCount
    if (s.turnId) activeTurnId.value = s.turnId
    if (s.lastError?.message) lastErrorMessage.value = s.lastError.message
  },
  onDelta: (text: string, event: TurnEventEnvelope) => {
    applyDelta(event.turnId, text)
  },
  onEvent: (event: TurnEventEnvelope) => {
    if (event.type === 'turn.started' || event.type === 'intent' || event.type === 'citation') {
      findOrCreateAssistantTurnMessage(event.turnId)
    }
  },
  onTerminal: (s: TurnPollingSnapshot) => {
    const tid = s.turnId
    if (!tid) return
    if (s.phase === 'completed') markAssistantDone(tid, 'done')
    else if (s.phase === 'cancelled') markAssistantDone(tid, 'cancelled')
    else if (s.phase === 'failed') markAssistantDone(tid, 'failed')
    sending.value = false
    scrollToBottom()
  },
  onError: (err) => {
    lastErrorMessage.value = err.message || '连接不稳定，正在重试'
  },
})

function ensureSession(): boolean {
  if (sessionId.value > 0) return true
  showToast('会话信息缺失，请返回重新开始')
  return false
}

async function loadHistory() {
  if (!sessionId.value) return
  loadingHistory.value = true
  try {
    const res = await http.get<any>(`/knows/chat/history/${sessionId.value}`)
    const list = Array.isArray(res) ? res : (Array.isArray(res?.rows) ? res.rows : (Array.isArray(res?.data) ? res.data : []))
    const mapped: ChatMsg[] = []
    for (const item of list) {
      const roleRaw = String(item?.role ?? item?.senderType ?? '').toLowerCase()
      const role: MsgRole = (roleRaw === 'user' || roleRaw === '1' || roleRaw === 'human') ? 'user' : 'assistant'
      const content = String(item?.content ?? item?.message ?? '').trim()
      if (!content) continue
      mapped.push({ id: nextMsgId('hist'), role, content, status: 'done' })
    }
    messages.value = mapped
    scrollToBottom()
  } catch {
    // history is best-effort; chat can still proceed
  } finally {
    loadingHistory.value = false
  }
}

async function onSend() {
  const content = draft.value.trim()
  if (!content || sending.value || isActivePhase.value || conflictTurnId.value) return
  if (!ensureSession()) return

  const userMsg: ChatMsg = { id: nextMsgId('user'), role: 'user', content, status: 'done' }
  messages.value.push(userMsg)
  draft.value = ''
  scrollToBottom()

  sending.value = true
  phase.value = 'submitting'
  lastErrorMessage.value = ''
  controller.markSubmitting()

  try {
    const result = await submitTurn(sessionId.value, content)
    activeTurnId.value = result.turnId
    const assistantMsg: ChatMsg = { id: nextMsgId('ai'), role: 'assistant', content: '', status: 'streaming', turnId: result.turnId }
    messages.value.push(assistantMsg)
    scrollToBottom()
    controller.start(result.turnId, 0, result.status ? (result.status as TurnPhase) : 'queued')
  } catch (e) {
    if (e instanceof TurnConflictError) {
      conflictTurnId.value = e.turnId ?? null
      phase.value = 'failed'
      sending.value = false
      lastErrorMessage.value = e.message
      showToast(e.message)
      return
    }
    const err = mapApiError(e, '发送失败，请稍后重试')
    phase.value = 'failed'
    sending.value = false
    lastErrorMessage.value = err.message
    // mark last user message context by showing toast; keep message
    showToast(err.message)
  }
}

function recoverConflict() {
  if (!conflictTurnId.value) return
  const tid = conflictTurnId.value
  conflictTurnId.value = null
  lastErrorMessage.value = ''
  sending.value = true
  findOrCreateAssistantTurnMessage(tid)
  controller.start(tid, lastSeq.value || 0, 'running')
  scrollToBottom()
}

async function cancelConflict() {
  if (!conflictTurnId.value) return
  const tid = conflictTurnId.value
  try {
    await cancelTurn(tid)
    showToast('已取消上一轮回答')
  } catch (e) {
    // best-effort cancel; still allow user to continue
    const err = mapApiError(e, '取消失败，请稍后重试')
    showToast(err.message)
  } finally {
    conflictTurnId.value = null
    sending.value = false
    phase.value = 'cancelled'
    markAssistantDone(tid, 'cancelled')
  }
}

function retryNow() {
  if (!activeTurnId.value) return
  lastErrorMessage.value = ''
  controller.retryNow()
}

onLoad((query) => {
  const q = (query || {}) as Record<string, any>
  const sid = Number(q.sessionId)
  if (Number.isInteger(sid) && sid > 0) sessionId.value = sid
  if (typeof q.careerName === 'string' && q.careerName) {
    try { careerName.value = decodeURIComponent(q.careerName) } catch { careerName.value = q.careerName }
  }
  try {
    const info = uni.getSystemInfoSync()
    reduceMotion.value = false // keep default; uni-app does not expose prefers-reduced-motion reliably
    void info
  } catch { /* ignore */ }
  void loadHistory()
})

onHide(() => { controller.pause() })
onShow(() => { controller.resume() })
onUnload(() => { controller.dispose() })
</script>

<style scoped>
.chat-page {
  padding: 0;
  background-color: #F5F6F7;
  min-height: 100vh;
  box-sizing: border-box;
}
.chat-top {
  position: sticky;
  top: 0;
  z-index: 10;
  padding: 20rpx 32rpx 20rpx;
  background-color: rgba(255, 255, 255, 0.96);
  border-bottom: 1rpx solid rgba(60, 60, 67, 0.08);
}
.chat-top__row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16rpx;
}
.chat-top__left {
  flex: 1;
  min-width: 0;
}
.chat-title {
  display: block;
  font-size: 34rpx;
  font-weight: 600;
  color: #1F2933;
  line-height: 1.3;
}
.chat-subtitle {
  display: block;
  margin-top: 6rpx;
  font-size: 22rpx;
  color: #7A8692;
  line-height: 1.5;
}
.status-pill {
  display: inline-flex;
  align-items: center;
  gap: 8rpx;
  padding: 10rpx 18rpx;
  border-radius: 999rpx;
  background-color: #F0F2F4;
  flex-shrink: 0;
}
.status-pill--active {
  background-color: #E8F3F2;
}
.status-pill--warn {
  background-color: #FFF4F2;
}
.status-pill--ok {
  background-color: #EEF7F2;
}
.status-pill__text {
  font-size: 22rpx;
  color: #4F5D6A;
  font-weight: 500;
}
.status-pill--active .status-pill__text { color: #145E63; }
.status-pill--warn .status-pill__text { color: #B23B2E; }
.status-pill--ok .status-pill__text { color: #126B4A; }
.status-dot {
  width: 12rpx;
  height: 12rpx;
  border-radius: 999rpx;
  background-color: #145E63;
  animation: breathe 1.2s ease-in-out infinite;
}
@keyframes breathe {
  0%, 100% { opacity: 0.35; transform: scale(0.9); }
  50% { opacity: 1; transform: scale(1); }
}
.chat-messages {
  height: calc(100vh - 220rpx);
  box-sizing: border-box;
}
.chat-messages__inner {
  padding: 24rpx 32rpx 220rpx;
}
.history-loading {
  padding-top: 16rpx;
}
.history-skeleton {
  height: 120rpx;
  width: 72%;
  margin-bottom: 20rpx;
}
.history-skeleton--short {
  width: 48%;
  margin-left: auto;
}
.empty-chat {
  padding: 120rpx 32rpx 40rpx;
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
}
.empty-chat__icon {
  width: 128rpx;
  height: 128rpx;
  border-radius: 32rpx;
  background-color: #FFFFFF;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 2rpx 8rpx rgba(16,24,32,0.04);
}
.empty-chat__title {
  margin-top: 28rpx;
  font-size: 34rpx;
  font-weight: 600;
  color: #1F2933;
}
.empty-chat__desc {
  margin-top: 12rpx;
  font-size: 26rpx;
  color: #6B7785;
  line-height: 1.6;
}
.bubble-row {
  display: flex;
  margin-bottom: 24rpx;
}
.bubble-row--ai { justify-content: flex-start; }
.bubble-row--user { justify-content: flex-end; }
.bubble-avatar {
  width: 56rpx;
  height: 56rpx;
  border-radius: 16rpx;
  background-color: #FFFFFF;
  display: flex;
  align-items: center;
  justify-content: center;
  margin-right: 16rpx;
  flex-shrink: 0;
  box-shadow: 0 2rpx 4rpx rgba(16,24,32,0.04);
}
.bubble {
  max-width: 78%;
  padding: 24rpx;
  border-radius: 24rpx;
  box-shadow: 0 2rpx 6rpx rgba(16,24,32,0.04);
  box-sizing: border-box;
}
.bubble--ai {
  background-color: #FFFFFF;
  border: 1rpx solid rgba(60,60,67,0.06);
}
.bubble--user {
  background-color: #F3F8F8;
  border: 1rpx solid rgba(20, 94, 99, 0.12);
}
.bubble__role {
  display: block;
  font-size: 22rpx;
  color: #7A8692;
  margin-bottom: 8rpx;
}
.bubble__text {
  display: block;
  font-size: 30rpx;
  color: #1F2933;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}
.bubble__meta {
  display: block;
  margin-top: 12rpx;
  font-size: 22rpx;
  color: #7A8692;
}
.bubble__meta--danger {
  color: #B23B2E;
}
.notice-card {
  margin: 8rpx 0 24rpx;
  padding: 24rpx;
  background-color: #FFFFFF;
  border-radius: 20rpx;
  border: 1rpx solid rgba(60,60,67,0.08);
}
.notice-card--warn {
  background-color: #FFF9F8;
  border-color: rgba(194, 65, 12, 0.12);
}
.notice-card__title {
  display: block;
  font-size: 28rpx;
  font-weight: 600;
  color: #1F2933;
}
.notice-card__desc {
  display: block;
  margin-top: 8rpx;
  font-size: 24rpx;
  color: #6B7785;
  line-height: 1.6;
}
.notice-card__actions {
  display: flex;
  gap: 16rpx;
  margin-top: 20rpx;
}
.notice-btn {
  min-width: 180rpx;
  min-height: 72rpx;
  padding: 0 24rpx;
  font-size: 26rpx;
}
.chat-input-bar {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  display: flex;
  align-items: flex-end;
  gap: 16rpx;
  padding: 16rpx 24rpx 16rpx;
  background-color: rgba(255, 255, 255, 0.96);
  border-top: 1rpx solid rgba(60, 60, 67, 0.08);
  box-sizing: border-box;
}
.input-wrap {
  flex: 1;
  min-width: 0;
}
.chat-input {
  width: 100%;
  min-height: 76rpx;
  max-height: 240rpx;
  padding: 20rpx 24rpx;
  background-color: #F4F6F7;
  border-radius: 20rpx;
  font-size: 30rpx;
  line-height: 1.5;
  color: #1F2933;
  box-sizing: border-box;
}
.send-btn {
  min-width: 136rpx;
  height: 76rpx;
  padding: 0 24rpx;
  border-radius: 20rpx;
  flex-shrink: 0;
}
.send-btn__text {
  font-size: 28rpx;
  font-weight: 600;
}
.bottom-anchor {
  width: 100%;
  height: 2rpx;
}
</style>
