<template>
  <div class="app-container knows-page knows-theme-v2 knows-page--chat chat-container">
    <!-- 顶部栏（无假默认值：加载中显示骨架占位） -->
    <div class="chat-header">
      <div class="header-left">
        <button type="button" class="back-btn knows-touch-target" aria-label="返回" @click="goBack">
          <KnowsIcon name="back" :size="18" />
        </button>
        <el-skeleton v-if="loadingHistory" animated class="header-skeleton">
          <template #template>
            <el-skeleton-item variant="text" style="width: 140px; height: 20px" />
          </template>
        </el-skeleton>
        <template v-else>
          <span class="header-title">{{ sessionMeta.roleName || 'AI面试' }}</span>
          <KnowsChip v-if="sessionMeta.difficultyLevel" tone="neutral" size="sm">难度 {{ sessionMeta.difficultyLevel }}</KnowsChip>
          <KnowsChip v-if="sessionMeta.pressureMode === '1'" tone="warning" size="sm">压力模式</KnowsChip>
          <KnowsChip v-if="archived" tone="info" size="sm">已归档（只读）</KnowsChip>
          <KnowsChip v-else-if="ended" tone="info" size="sm">已结束</KnowsChip>
        </template>
      </div>
      <div class="header-right">
        <el-dropdown v-if="canOperateMenu" trigger="click" popper-class="knows-layer" @command="handleContextMenu">
          <button type="button" class="more-btn knows-touch-target" aria-label="更多操作">
            <KnowsIcon name="chevron-down" :size="18" />
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item v-hasPermi="['knows:chat:clear']" command="clear" :disabled="ended || archived || isBusy">清空上下文</el-dropdown-item>
              <el-dropdown-item v-hasPermi="['knows:session:end']" command="end" divided :disabled="ended || archived">结束面试</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </div>

    <!-- 断线续传横幅（仅 reconnecting 态出现） -->
    <div v-if="turnState === 'reconnecting'" class="status-banner banner-reconnecting">
      <span>网络波动，正在从 #{{ reconnectInfo?.afterSeq ?? lastSeq }} 续传中...</span>
      <KnowsButton type="warning" plain size="sm" class="knows-touch-target-mobile" @click="reconnectNow">立即重连</KnowsButton>
    </div>

    <!-- 冲突 / 限流轻量提示条 -->
    <div v-else-if="turnState === 'conflict' || turnState === 'rate_limited'" class="status-banner banner-warning">
      <span>{{ lastError?.userMessage || '当前请求受限，请稍后重试' }}</span>
      <KnowsButton v-if="failedTurn" type="warning" plain size="sm" class="knows-touch-target-mobile" @click="retryLastTurn()">重试本轮</KnowsButton>
    </div>

    <!-- 消息列表 -->
    <div class="chat-messages" ref="messagesRef">
      <div class="chat-read-column">
        <div v-if="!loadingHistory && !messages.length && !isBusy" class="chat-empty">
          <KnowsIcon name="ai" :size="40" class="empty-icon" />
          <p class="empty-title">面试即将开始</p>
          <p class="empty-desc">发送第一条消息，{{ sessionMeta.roleName || 'AI面试官' }} 将开始提问</p>
        </div>
        <ChatMessage
          v-for="(msg, idx) in messages"
          :key="msg.recordId ?? msg.turnId ?? idx"
          :sender="msg.sender"
          :content="msg.content"
          :created-at="msg.createdAt"
          :question-score="msg.questionScore"
          :suggestion="msg.suggestion"
          :role-name="sessionMeta.roleName || 'AI面试官'"
          :intent="msg.intent"
          :citations="msg.citations || []"
          :failed="Boolean(msg.failed)"
          :error-code="msg.errorCode || ''"
          :error-message="msg.errorMessage || ''"
        >
          <template v-if="msg.failed" #retry>
            <KnowsButton type="danger" plain size="sm" class="knows-touch-target-mobile" :disabled="isBusy || ended || archived" @click="retryLastTurn(msg)">
              重试本轮
            </KnowsButton>
          </template>
        </ChatMessage>
        <!-- 流式渲染占位 -->
        <div v-if="isBusy" class="chat-streaming">
          <ChatMessage
            sender="a"
            :content="streamContent || '正在思考中...'"
            :citations="streamCitations"
            :role-name="sessionMeta.roleName || 'AI面试官'"
          />
        </div>
      </div>
    </div>

    <!-- 流式期停止生成栏 -->
    <div v-if="isBusy" class="stop-bar">
      <KnowsButton type="danger" plain size="sm" icon="stop-square" class="knows-touch-target-mobile" @click="stopGeneration">
        停止生成
      </KnowsButton>
    </div>

    <!-- 输入区（归档/已结束只读禁用） -->
    <ChatInput
      ref="inputRef"
      :disabled="!sessionId || isBusy || ended || archived || !canSend"
      :session-id="sessionId"
      @send="handleSend"
    />
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'
import { knowsConfirm, knowsMessage } from '@/knows-core/feedback'
import auth from '@/plugins/auth'
import ChatMessage from './components/ChatMessage.vue'
import ChatInput from './components/ChatInput.vue'
import { clearChatContext, endSession } from '@/api/knows/chat'
import { getConfigKey } from '@/api/system/config'
import { useChatTurn } from './useChatTurn'

const route = useRoute()
const router = useRouter()
const canSend = computed(() => auth.hasPermi('knows:chat:send'))
const canOperateMenu = computed(() => auth.hasPermiOr(['knows:chat:clear', 'knows:session:end']))

const keepRounds = ref(5)
const messagesRef = ref(null)
const inputRef = ref(null)

function scrollToBottom() {
  nextTick(() => {
    if (messagesRef.value) {
      messagesRef.value.scrollTop = messagesRef.value.scrollHeight
    }
  })
}

const {
  sessionId,
  turnState,
  loadingHistory,
  sessionMeta,
  messages,
  ended,
  archived,
  lastSeq,
  streamContent,
  streamCitations,
  reconnectInfo,
  lastError,
  failedTurn,
  isBusy,
  loadHistory,
  sendMessage,
  stopGeneration,
  retryLastTurn,
  reconnectNow,
  dispose,
} = useChatTurn({
  sessionId: String(route.query.sessionId || ''),
  onContentUpdate: scrollToBottom,
  onSessionEnded: (payload) => {
    knowsConfirm(
      payload?.message || '面试已结束，正在生成复盘总结',
      '面试已结束',
      { confirmButtonText: '查看复盘', cancelButtonText: '留在本页', type: 'success' }
    ).then(() => {
      router.push({ path: route.path.startsWith('/app') ? '/app/review' : '/knows/review' })
    }).catch(() => {})
  },
  onTurnError: (err) => {
    if (err?.userMessage) {
      knowsMessage.error(err.userMessage)
    }
  },
})

async function handleSend(content) {
  if (!canSend.value) return
  if (!sessionId.value) {
    const startPath = route.path.startsWith('/app') ? '/app/start' : '/knows/start'
    router.push({ path: auth.hasPermi('knows:session:create') ? startPath : '/index' })
    return
  }
  await sendMessage(content)
}

async function loadKeepRoundsConfig() {
  try {
    const res = await getConfigKey('knows.context.keepRounds')
    const n = Number(res.data)
    if (Number.isInteger(n) && n > 0) keepRounds.value = n
  } catch {
    // 配置读取失败，沿用默认 5 轮
  }
}

async function handleContextMenu(command) {
  if (ended.value || archived.value) return
  if (command === 'clear') {
    knowsConfirm('请选择清空方式：', '清空上下文', {
      distinguishCancelAndClose: true,
      confirmButtonText: '全部清空',
      cancelButtonText: '保留最近' + keepRounds.value + '轮',
      type: 'warning',
    }).then(async () => {
      await clearChatContext({ sessionId: sessionId.value, mode: 'all' })
      messages.value = []
      knowsMessage.success('已全部清空')
    }).catch(async (action) => {
      if (action === 'cancel') {
        await clearChatContext({ sessionId: sessionId.value, mode: 'recent', keepRounds: keepRounds.value })
        await loadHistory()
        knowsMessage.success('已保留最近' + keepRounds.value + '轮')
      }
    })
  } else if (command === 'end') {
    knowsConfirm('确认结束当前面试？').then(async () => {
      await endSession(sessionId.value)
      ended.value = true
      knowsMessage.success('面试已结束')
    }).catch(() => {})
  }
}

function goBack() {
  const startPath = route.path.startsWith('/app') ? '/app/start' : '/knows/start'
  router.push(auth.hasPermi('knows:session:create') ? startPath : '/index')
}

onMounted(() => {
  if (sessionId.value) loadHistory()
  loadKeepRoundsConfig()
  nextTick(() => inputRef.value?.focus())
})

onBeforeUnmount(() => {
  dispose()
})
</script>

<style scoped lang="scss">
.chat-container {
  display: flex; flex-direction: column; height: 100%; min-height: 0;
  background: var(--knows-surface-page);
  color: var(--knows-text-primary);
  font-family: var(--knows-font-family-base);
}
.chat-header {
  display: flex; justify-content: space-between; align-items: center;
  min-height: 56px; padding: 0 var(--knows-space-5);
  background: var(--knows-surface); border-bottom: 1px solid var(--knows-border-subtle);
  flex-shrink: 0;
}
.header-left { display: flex; align-items: center; gap: var(--knows-space-2); min-width: 0; }
.header-right { display: flex; flex: none; align-items: center; }
.back-btn, .more-btn {
  display: inline-flex; align-items: center; justify-content: center;
  width: var(--knows-touch-min); height: var(--knows-touch-min);
  border: 0; border-radius: var(--knows-radius-circle);
  background: transparent; color: var(--knows-text-secondary); cursor: pointer;
  &:hover { background: var(--knows-surface-muted); color: var(--knows-color-primary); }
}
.header-skeleton { display: inline-flex; align-items: center; width: 140px; }
.header-title {
  font-size: var(--knows-font-md); font-weight: var(--knows-font-weight-semibold);
  color: var(--knows-text-primary); white-space: nowrap;
}
.status-banner {
  display: flex; align-items: center; justify-content: space-between;
  gap: var(--knows-space-3); padding: var(--knows-space-2) var(--knows-space-5);
  font-size: var(--knows-font-sm); flex-shrink: 0;
}
.banner-reconnecting,
.banner-warning {
  background: var(--knows-color-warning-soft);
  color: var(--knows-color-warning-ink);
  border-bottom: 1px solid var(--knows-color-warning-border);
}
.chat-messages {
  flex: 1; min-height: 0; overflow-y: auto;
  padding: var(--knows-space-6) var(--knows-space-5);
}
.chat-read-column {
  width: 100%; max-width: var(--knows-chat-read-width); margin: 0 auto;
}
.chat-empty {
  display: flex; flex-direction: column; align-items: center; justify-content: center;
  min-height: 240px; text-align: center;
  .empty-icon { color: var(--knows-text-tertiary); margin-bottom: var(--knows-space-3); }
  .empty-title { margin: var(--knows-space-3) 0 var(--knows-space-2); font-size: var(--knows-font-md); font-weight: var(--knows-font-weight-semibold); color: var(--knows-text-primary); }
  .empty-desc { margin: 0; font-size: var(--knows-font-sm); color: var(--knows-text-tertiary); }
}
.chat-streaming { opacity: 0.9; }
.stop-bar {
  display: flex; justify-content: center; flex-shrink: 0;
  padding: var(--knows-space-2) var(--knows-space-5) 0;
  background: var(--knows-surface);
}
</style>
