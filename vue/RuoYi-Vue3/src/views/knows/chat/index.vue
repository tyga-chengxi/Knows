<template>
  <div class="chat-container">
    <!-- 顶部栏（无假默认值：加载中显示骨架占位） -->
    <div class="chat-header">
      <div class="header-left">
        <el-button text icon="ArrowLeft" class="back-btn" @click="goBack" />
        <el-skeleton v-if="loadingHistory" animated class="header-skeleton">
          <template #template>
            <el-skeleton-item variant="text" style="width: 140px; height: 20px" />
          </template>
        </el-skeleton>
        <template v-else>
          <span class="header-title">{{ sessionMeta.roleName || 'AI面试' }}</span>
          <span v-if="sessionMeta.difficultyLevel" class="header-tag tag-difficulty">难度 {{ sessionMeta.difficultyLevel }}</span>
          <span v-if="sessionMeta.pressureMode === '1'" class="header-tag tag-pressure">压力模式</span>
          <el-tag v-if="archived" size="small" type="info" effect="plain">已归档（只读）</el-tag>
          <el-tag v-else-if="ended" size="small" type="info" effect="plain">已结束</el-tag>
        </template>
      </div>
      <div class="header-right">
        <el-dropdown v-if="canOperateMenu" trigger="click" @command="handleContextMenu">
          <el-button text icon="MoreFilled" />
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
      <el-button size="small" type="warning" plain @click="reconnectNow">立即重连</el-button>
    </div>

    <!-- 冲突 / 限流轻量提示条 -->
    <div v-else-if="turnState === 'conflict' || turnState === 'rate_limited'" class="status-banner banner-warning">
      <span>{{ lastError?.userMessage || '当前请求受限，请稍后重试' }}</span>
      <el-button v-if="failedTurn" size="small" type="warning" plain @click="retryLastTurn()">重试本轮</el-button>
    </div>

    <!-- 消息列表 -->
    <div class="chat-messages" ref="messagesRef">
      <div v-if="!loadingHistory && !messages.length && !isBusy" class="chat-empty">
        <el-icon :size="44" color="#C9CDD4"><ChatDotRound /></el-icon>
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
          <el-button size="small" type="danger" plain :disabled="isBusy || ended || archived" @click="retryLastTurn(msg)">重试本轮</el-button>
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

    <!-- 流式期停止生成栏 -->
    <div v-if="isBusy" class="stop-bar">
      <el-button size="small" type="danger" plain @click="stopGeneration">■ 停止生成</el-button>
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
import { ChatDotRound } from '@element-plus/icons-vue'
import { ElMessageBox, ElMessage } from 'element-plus'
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
    ElMessageBox.confirm(
      payload?.message || '面试已结束，正在生成复盘总结',
      '面试已结束',
      { confirmButtonText: '查看复盘', cancelButtonText: '留在本页', type: 'success' }
    ).then(() => {
      router.push({ path: route.path.startsWith('/app') ? '/app/review' : '/knows/review' })
    }).catch(() => {})
  },
  onTurnError: (err) => {
    if (err?.userMessage) {
      ElMessage.error(err.userMessage)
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
    ElMessageBox.confirm('请选择清空方式：', '清空上下文', {
      distinguishCancelAndClose: true,
      confirmButtonText: '全部清空',
      cancelButtonText: '保留最近' + keepRounds.value + '轮',
      type: 'warning',
    }).then(async () => {
      await clearChatContext({ sessionId: sessionId.value, mode: 'all' })
      messages.value = []
      ElMessage.success('已全部清空')
    }).catch(async (action) => {
      if (action === 'cancel') {
        await clearChatContext({ sessionId: sessionId.value, mode: 'recent', keepRounds: keepRounds.value })
        await loadHistory()
        ElMessage.success('已保留最近' + keepRounds.value + '轮')
      }
    })
  } else if (command === 'end') {
    ElMessageBox.confirm('确认结束当前面试？').then(async () => {
      await endSession(sessionId.value)
      ended.value = true
      ElMessage.success('面试已结束')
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
  display: flex;
  flex-direction: column;
  height: calc(100vh - 84px);
  background: #f7f8fa;
}
.chat-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px 24px;
  background: #fff;
  border-bottom: 1px solid #e5e6eb;
  flex-shrink: 0;
}
.header-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.header-skeleton {
  display: inline-flex;
  align-items: center;
  width: 140px;
}
.back-btn { color: #4e5969; }
.header-title {
  font-size: 16px;
  font-weight: 600;
  color: #1d2129;
  white-space: nowrap;
}
.header-tag {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  font-size: 12px;
  line-height: 18px;
  border-radius: 4px;
  white-space: nowrap;
}
.tag-difficulty { color: #4e5969; background: #f2f3f5; }
.tag-pressure { color: var(--el-color-danger); background: var(--el-color-danger-light-9); }
.status-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 24px;
  font-size: 13px;
  flex-shrink: 0;
}
.banner-reconnecting,
.banner-warning {
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning-dark-2);
  border-bottom: 1px solid var(--el-color-warning-light-7);
}
.chat-messages {
  flex: 1;
  overflow-y: auto;
  padding: 24px 24px 16px;
}
.chat-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  height: 100%;
  .empty-title { margin: 16px 0 8px; font-size: 16px; font-weight: 600; color: #1d2129; }
  .empty-desc { margin: 0; font-size: 13px; color: #86909c; }
}
.chat-streaming { opacity: 0.9; }
.stop-bar {
  display: flex;
  justify-content: center;
  padding: 8px 24px 0;
  background: #fff;
}
</style>
