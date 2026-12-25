<template>
  <div class="chat-container">
    <!-- 顶部栏 -->
    <div class="chat-header">
      <div class="header-left">
        <el-button text icon="ArrowLeft" class="back-btn" @click="goBack" />
        <span class="header-title">{{ roleName || 'AI面试' }}</span>
        <span v-if="difficultyLevel" class="header-tag tag-difficulty">难度 {{ difficultyLevel }}</span>
        <span v-if="pressureMode === '1'" class="header-tag tag-pressure">压力模式</span>
      </div>
      <div class="header-right">
        <el-dropdown v-if="canOperateMenu" trigger="click" @command="handleContextMenu">
          <el-button text icon="MoreFilled" />
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item v-hasPermi="['knows:chat:clear']" command="clear">清空上下文</el-dropdown-item>
              <el-dropdown-item v-hasPermi="['knows:session:end']" command="end" divided>结束面试</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </div>

    <!-- 消息列表 -->
    <div class="chat-messages" ref="messagesRef">
      <div v-if="!messages.length" class="chat-empty">
        <el-icon :size="44" color="#C9CDD4"><ChatDotRound /></el-icon>
        <p class="empty-title">面试即将开始</p>
        <p class="empty-desc">发送第一条消息，{{ roleName || 'AI面试官' }} 将开始提问</p>
      </div>
      <ChatMessage
        v-for="(msg, idx) in messages"
        :key="idx"
        :sender="msg.sender"
        :content="msg.content"
        :created-at="msg.createdAt"
        :question-score="msg.questionScore"
        :suggestion="msg.suggestion"
        :role-name="roleName"
        :intent="msg.intent"
      />
      <!-- 流式渲染占位 -->
      <div v-if="streaming" class="chat-streaming">
        <ChatMessage
          sender="a"
          :content="streamContent"
          :role-name="roleName"
        />
      </div>
    </div>

    <!-- 输入区 -->
    <ChatInput
      ref="inputRef"
      :disabled="!sessionId || streaming || ended || !canSend"
      :session-id="sessionId"
      @send="handleSend"
    />
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, MoreFilled, ChatDotRound } from '@element-plus/icons-vue'
import { ElMessageBox, ElMessage } from 'element-plus'
import auth from '@/plugins/auth'
import ChatMessage from './components/ChatMessage.vue'
import ChatInput from './components/ChatInput.vue'
import { getChatHistory, clearChatContext, endSession } from '@/api/knows/chat'
import { getConfigKey } from '@/api/system/config'
import { requestStream } from '@/utils/stream'

const route = useRoute()
const router = useRouter()
const canSend = computed(() => auth.hasPermi('knows:chat:send'))
const canOperateMenu = computed(() => auth.hasPermiOr(['knows:chat:clear', 'knows:session:end']))

const sessionId = ref(route.query.sessionId || '')
const roleName = ref('资深后端开发')
const difficultyLevel = ref(4)
const pressureMode = ref('1')
// 清空上下文-保留轮数（后台可配置 knows.context.keepRounds，默认5）
const keepRounds = ref(5)
const messages = ref([])
const streaming = ref(false)
const streamContent = ref('')
const ended = ref(false)
const messagesRef = ref(null)
const inputRef = ref(null)
let activeController = null

/** 加载会话历史 */
async function loadHistory() {
  if (!sessionId.value) return
  try {
    const res = await getChatHistory(sessionId.value)
    if (res.data) {
      messages.value = res.data.messages || []
      // 阶段3+4：头部信息由会话快照驱动（面试官名/难度/压力模式）
      roleName.value = res.data.interviewerName || roleName.value
      difficultyLevel.value = res.data.difficultyLevel
      pressureMode.value = res.data.pressureMode
      // 会话状态 0进行中 / 1已结束 / 2已归档：非进行中视为 ended，阻止继续发送
      if (res.data.status !== undefined && res.data.status !== null) {
        ended.value = Number(res.data.status) !== 0
      }
    }
  } catch (e) {
    // 新会话没有历史，忽略
  }
}

/** 发送消息（SSE 流式） */
async function handleSend(content) {
  if (!canSend.value) return
  // 没有 sessionId：阶段3起创建入口唯一化，统一跳转三步向导 start 页（无权回首页）
  if (!sessionId.value) {
    router.push({ path: auth.hasPermi('knows:session:create') ? '/knows/start' : '/index' })
    return
  }

  // 添加用户消息到列表（intent 待后端 intent 事件回填）
  const optimisticMessage = {
    sender: 'u',
    content: content,
    intent: '',
    createdAt: new Date().toISOString()
  }
  messages.value.push(optimisticMessage)
  const optimisticRef = messages.value[messages.value.length - 1]
  scrollToBottom()

  // 开始流式请求
  streaming.value = true
  streamContent.value = ''
  let rolledBack = false
  const rollbackOptimistic = () => {
    if (rolledBack) return
    rolledBack = true
    const idx = messages.value.indexOf(optimisticRef)
    if (idx !== -1) {
      messages.value.splice(idx, 1)
    }
    streamContent.value = ''
  }

  const controller = new AbortController()
  activeController = controller

  try {
    await requestStream({
      sessionId: sessionId.value,
      content: content,
      signal: controller.signal,
      onStart: () => {
        streaming.value = true
        scrollToBottom()
      },
      onIntent: (payload) => {
        // 意图结果先于正文到达：直接标在刚才那条用户消息上，用户立即看到"已跳过/重新提问"等反馈
        if (optimisticRef) {
          optimisticRef.intent = payload.intent || ''
        }
        scrollToBottom()
      },
      onToken: (token) => {
        streamContent.value += token
        scrollToBottom()
      },
      onEnd: (result) => {
        // 结束意图：后端已直接结束会话（未生成正文），引导去复盘
        if (result && result.ended) {
          streamContent.value = ''
          streaming.value = false
          ended.value = true
          scrollToBottom()
          ElMessageBox.confirm(
            result.message || '面试已结束，正在生成复盘总结',
            '面试已结束',
            { confirmButtonText: '查看复盘', cancelButtonText: '留在本页', type: 'success' }
          ).then(() => {
            router.push({ path: '/knows/review' })
          }).catch(() => {})
          return
        }
        // 流结束，把流内容转为正式消息；空回复不入列表
        if (streamContent.value.trim()) {
          messages.value.push({
            sender: 'a',
            content: streamContent.value,
            questionScore: result?.questionScore || null,
            suggestion: result?.suggestion || '',
            createdAt: new Date().toISOString()
          })
        }
        streamContent.value = ''
        streaming.value = false
        scrollToBottom()
      },
      onError: (error) => {
        // 失败/取消：回滚乐观用户消息，恢复输入
        rollbackOptimistic()
        streaming.value = false
        if (error?.name !== 'AbortError') {
          ElMessage.error('AI响应异常: ' + (error?.userMessage || error?.message || '未知错误'))
        }
      },
      onSettled: () => {
        streaming.value = false
      }
    })
  } catch (error) {
    rollbackOptimistic()
    if (error?.name !== 'AbortError') {
      ElMessage.error('AI响应异常: ' + (error?.userMessage || error?.message || '未知错误'))
    }
  } finally {
    if (activeController === controller) {
      activeController = null
    }
    streaming.value = false
  }
}

/** 加载后台可配置的保留轮数（knows.context.keepRounds，失败回退5） */
async function loadKeepRoundsConfig() {
  try {
    const res = await getConfigKey('knows.context.keepRounds')
    const n = Number(res.data)
    if (Number.isInteger(n) && n > 0) {
      keepRounds.value = n
    }
  } catch (e) {
    // 配置读取失败，沿用默认5
  }
}

/** 清空上下文 */
async function handleContextMenu(command) {
  if (command === 'clear') {
    ElMessageBox.confirm(
      '请选择清空方式：',
      '清空上下文',
      {
        distinguishCancelAndClose: true,
        confirmButtonText: '全部清空',
        cancelButtonText: '保留最近' + keepRounds.value + '轮',
        type: 'warning'
      }
    ).then(async () => {
      // 确认 = 全部清空
      await clearChatContext({ sessionId: sessionId.value, mode: 'all' })
      messages.value = []
      ElMessage.success('已全部清空')
    }).catch(async (action) => {
      if (action === 'cancel') {
        // 取消 = 保留最近N轮（N 来自后台配置）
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

/** 返回（回到开始向导重新选择；旧 /knows/role 已随角色管理退役） */
function goBack() {
  router.push(auth.hasPermi('knows:session:create') ? '/knows/start' : '/index')
}

/** 滚动到底部 */
function scrollToBottom() {
  nextTick(() => {
    if (messagesRef.value) {
      messagesRef.value.scrollTop = messagesRef.value.scrollHeight
    }
  })
}

onMounted(() => {
  if (sessionId.value) {
    loadHistory()
  }
  loadKeepRoundsConfig()
  nextTick(() => inputRef.value?.focus())
})

// 离页取消在途 SSE 请求，避免后台继续流式输出与监听泄漏
onBeforeUnmount(() => {
  if (activeController) {
    activeController.abort()
    activeController = null
  }
})
</script>

<style scoped lang="scss">
.chat-container {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 84px);
  background: #f7f8fa;
}

/* 顶部栏 */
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
.back-btn {
  color: #4e5969;
}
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
.tag-difficulty {
  color: #4e5969;
  background: #f2f3f5;
}
.tag-pressure {
  color: #f53f3f;
  background: #fff2f2;
}

/* 消息列表 */
.chat-messages {
  flex: 1;
  overflow-y: auto;
  padding: 24px 24px 16px;
}

/* 空白初始状态 */
.chat-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  height: 100%;

  .empty-title {
    margin: 16px 0 8px;
    font-size: 16px;
    font-weight: 600;
    color: #1d2129;
  }
  .empty-desc {
    margin: 0;
    font-size: 13px;
    color: #86909c;
  }
}

.chat-streaming {
  opacity: 0.8;
}
</style>
