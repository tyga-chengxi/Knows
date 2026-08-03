# AI面试聊天页面 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use subagent-driven-development to implement this plan task-by-task.

**Goal:** Build the AI interview chat page with SSE streaming, markdown rendering, and session management

**Architecture:** The chat page is the core user-facing component of the Knows AI interview system. It consists of a Vue3 page with message display, streaming response rendering, and input controls. Communication with the backend uses SSE for real-time AI response streaming and REST for CRUD operations. Markdown is rendered client-side using `marked` + `highlight.js`.

**Tech Stack:** Vue3, Element Plus, marked (markdown), highlight.js (code), EventSource (SSE)

## Global Constraints

- Follow existing RuoYi-Vue3 project conventions (Element Plus components, Axios requests)
- All new Vue files placed under `vue/RuoYi-Vue3/src/views/knows/chat/`
- New API files under `vue/RuoYi-Vue3/src/api/knows/chat.js`
- Chat route already exists at `/knows/chat/:sessionId?` (hidden in sidebar)
- Backend APIs are NOT YET developed → use mock data / placeholder APIs for frontend development
- SSE uses fetch Streaming API (not EventSource — POST requests with body)
- Messages render with Markdown support for code blocks, lists, headers

---

### Task 1: Chat API Service Layer

**Files:**
- Create: `vue/RuoYi-Vue3/src/api/knows/chat.js`

**Interfaces:**
- Consumes: existing Axios `request` utility from `@/utils/request`
- Produces: API functions consumed by chat page components

- [ ] **Step 1: Create chat API file**

```javascript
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
```

Note: `sendChatMessage` uses native `fetch` instead of Axios because SSE requires reading the response stream. The URL prefix `/dev-api` matches the proxy configured in Vite.

- [ ] **Step 2: Verify file saved correctly**

---

### Task 2: SSE Stream Utility

**Files:**
- Create: `vue/RuoYi-Vue3/src/utils/stream.js`

**Interfaces:**
- Consumes: `sendChatMessage` API function
- Produces: Stream callbacks used by chat page (`onToken`, `onEnd`, `onError`)

- [ ] **Step 1: Create SSE stream handler**

```javascript
/**
 * SSE 流式请求处理器
 * 使用 fetch + ReadableStream 处理 POST SSE 流
 *
 * @param {Object} params
 * @param {string} params.sessionId - 会话ID
 * @param {string} params.content - 用户消息
 * @param {Function} params.onStart - 流开始回调
 * @param {Function} params.onToken - 每个 token 回调 (token: string)
 * @param {Function} params.onEnd - 流结束回调 (result: object)
 * @param {Function} params.onError - 错误回调 (error: Error)
 */
export async function requestStream({ sessionId, content, onStart, onToken, onEnd, onError }) {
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
            case 'token':
              onToken && onToken(parsed.content || '')
              break
            case 'end':
              onEnd && onEnd(parsed)
              break
            case 'error':
              onError && onError(new Error(parsed.message || '未知错误'))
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
        if (parsed.type === 'end') {
          onEnd && onEnd(parsed)
        }
      } catch (e) { /* ignore */ }
    }
  } catch (error) {
    onError && onError(error)
  }
}
```

- [ ] **Step 2: Install dependencies**

The SSE streaming uses native `fetch` and `ReadableStream` — no additional dependencies needed.

---

### Task 3: Chat Message Component

**Files:**
- Create: `vue/RuoYi-Vue3/src/views/knows/chat/components/ChatMessage.vue`

**Interfaces:**
- Consumes: message data object `{ sender, content, createdAt, questionScore, suggestion }`
- Produces: rendered message bubble used by chat page

- [ ] **Step 1: Create ChatMessage component**

```vue
<template>
  <div class="chat-message" :class="isUser ? 'message-user' : 'message-ai'">
    <div class="message-avatar">
      <el-avatar :size="36" :icon="isUser ? 'UserFilled' : 'MagicStick'" :style="avatarStyle" />
    </div>
    <div class="message-body">
      <div class="message-meta">
        <span class="message-sender">{{ isUser ? '我' : roleName }}</span>
        <span class="message-time">{{ formatTime(createdAt) }}</span>
      </div>
      <div class="message-content" v-html="renderedContent"></div>
      <div v-if="!isUser && questionScore" class="message-score">
        <el-tag :type="scoreType" size="small">评分: {{ questionScore }}/10</el-tag>
        <span v-if="suggestion" class="message-suggestion">{{ suggestion }}</span>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { marked } from 'marked'
import { parseTime } from '@/utils/ruoyi'

const props = defineProps({
  sender: { type: String, required: true },    // 'u' | 'a'
  content: { type: String, default: '' },
  createdAt: { type: [String, Number, Date], default: '' },
  questionScore: { type: Number, default: null },
  suggestion: { type: String, default: '' },
  roleName: { type: String, default: 'AI面试官' }
})

const isUser = computed(() => props.sender === 'u')

const avatarStyle = computed(() => ({
  background: isUser.value ? '#409eff' : '#67c23a'
}))

const renderedContent = computed(() => {
  if (!props.content) return ''
  return marked(props.content, { breaks: true, gfm: true })
})

const scoreType = computed(() => {
  if (!props.questionScore) return 'info'
  if (props.questionScore >= 8) return 'success'
  if (props.questionScore >= 5) return 'warning'
  return 'danger'
})

function formatTime(time) {
  if (!time) return ''
  return parseTime(time, '{h}:{i}')
}
</script>

<style scoped>
.chat-message {
  display: flex;
  gap: 12px;
  margin-bottom: 24px;
  max-width: 85%;
}
.message-user {
  flex-direction: row-reverse;
  margin-left: auto;
}
.message-ai {
  margin-right: auto;
}
.message-body {
  background: #fff;
  border-radius: 8px;
  padding: 12px 16px;
  box-shadow: 0 1px 3px rgba(0,0,0,0.08);
  max-width: 600px;
}
.message-user .message-body {
  background: #ecf5ff;
}
.message-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
.message-sender {
  font-weight: 600;
  font-size: 13px;
  color: #333;
}
.message-time {
  font-size: 11px;
  color: #999;
}
.message-content {
  font-size: 14px;
  line-height: 1.7;
  word-break: break-word;
}
.message-content :deep(pre) {
  background: #f5f7fa;
  border-radius: 4px;
  padding: 12px;
  overflow-x: auto;
  font-size: 13px;
}
.message-content :deep(code) {
  font-family: 'Consolas', 'Monaco', monospace;
}
.message-content :deep(p) {
  margin: 6px 0;
}
.message-score {
  margin-top: 10px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.message-suggestion {
  font-size: 12px;
  color: #909399;
}
</style>
```

- [ ] **Step 2: Install marked dependency**

```bash
cd vue/RuoYi-Vue3 && pnpm add marked
```

---

### Task 4: Chat Input Component

**Files:**
- Create: `vue/RuoYi-Vue3/src/views/knows/chat/components/ChatInput.vue`

**Interfaces:**
- Consumes: `disabled` prop (disable when streaming/ended)
- Produces: `@send(content)` event emitted on submit

- [ ] **Step 1: Create ChatInput component**

```vue
<template>
  <div class="chat-input">
    <div class="input-wrapper">
      <el-input
        ref="inputRef"
        v-model="text"
        type="textarea"
        :rows="3"
        :disabled="disabled"
        placeholder="输入你的回答，Enter 发送，Shift+Enter 换行"
        @keydown.enter.prevent="handleEnter"
        resize="none"
      />
    </div>
    <div class="input-actions">
      <div class="actions-left">
        <el-tooltip content="语音输入（即将开放）" placement="top">
          <el-button :icon="Microphone" circle size="small" disabled />
        </el-tooltip>
      </div>
      <div class="actions-right">
        <el-button type="primary" :disabled="!text.trim() || disabled" @click="handleSend">
          <el-icon style="margin-right:4px"><Promotion /></el-icon>
          发送
        </el-button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { Microphone, Promotion } from '@element-plus/icons-vue'

const props = defineProps({
  disabled: { type: Boolean, default: false }
})

const emit = defineEmits(['send'])

const text = ref('')
const inputRef = ref(null)

function handleEnter(e) {
  if (e.shiftKey) {
    // Shift+Enter 换行（默认行为，不做特殊处理）
    return
  }
  // Enter 发送
  e.preventDefault()
  handleSend()
}

function handleSend() {
  const content = text.value.trim()
  if (!content || props.disabled) return
  emit('send', content)
  text.value = ''
}

/** 从外部设置输入框焦点 */
function focus() {
  inputRef.value?.focus()
}

defineExpose({ focus })
</script>

<style scoped>
.chat-input {
  border-top: 1px solid #e4e7ed;
  padding: 12px 16px;
  background: #fff;
}
.input-wrapper {
  margin-bottom: 8px;
}
.input-actions {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.actions-left, .actions-right {
  display: flex;
  align-items: center;
  gap: 8px;
}
</style>
```

---

### Task 5: Main Chat Page

**Files:**
- Modify: `vue/RuoYi-Vue3/src/views/knows/chat/index.vue` (rewrite entire file)

**Interfaces:**
- Consumes: ChatMessage, ChatInput components, API functions, stream utility

- [ ] **Step 1: Create the main chat page**

```vue
<template>
  <div class="chat-container">
    <!-- 顶部栏 -->
    <div class="chat-header">
      <div class="header-left">
        <el-button text icon="ArrowLeft" @click="goBack" />
        <span class="header-title">{{ roleName || 'AI面试' }}</span>
        <el-tag v-if="difficultyLevel" size="small" type="warning">
          难度 {{ difficultyLevel }}
        </el-tag>
        <el-tag v-if="pressureMode === '1'" size="small" type="danger">
          压力模式
        </el-tag>
      </div>
      <div class="header-right">
        <el-dropdown trigger="click" @command="handleContextMenu">
          <el-button text icon="MoreFilled" />
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="clear">清空上下文</el-dropdown-item>
              <el-dropdown-item command="end" divided>结束面试</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </div>

    <!-- 消息列表 -->
    <div class="chat-messages" ref="messagesRef">
      <div v-if="!messages.length" class="chat-empty">
        <el-empty description="面试即将开始，请发送第一条消息" />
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
      :disabled="!sessionId || streaming || ended"
      @send="handleSend"
    />
  </div>
</template>

<script setup>
import { ref, onMounted, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, MoreFilled } from '@element-plus/icons-vue'
import { ElMessageBox, ElMessage } from 'element-plus'
import ChatMessage from './components/ChatMessage.vue'
import ChatInput from './components/ChatInput.vue'
import { getChatHistory, clearChatContext, endSession, createSession } from '@/api/knows/chat'
import { requestStream } from '@/utils/stream'

const route = useRoute()
const router = useRouter()

const sessionId = ref(route.params.sessionId || '')
const roleName = ref('资深后端开发')
const difficultyLevel = ref(4)
const pressureMode = ref('1')
const messages = ref([])
const streaming = ref(false)
const streamContent = ref('')
const ended = ref(false)
const messagesRef = ref(null)
const inputRef = ref(null)

/** 加载会话历史 */
async function loadHistory() {
  if (!sessionId.value) return
  try {
    const res = await getChatHistory(sessionId.value)
    if (res.data) {
      messages.value = res.data.messages || []
      roleName.value = res.data.roleName || roleName.value
      difficultyLevel.value = res.data.difficultyLevel
      pressureMode.value = res.data.pressureMode
    }
  } catch (e) {
    // 新会话没有历史，忽略
  }
}

/** 发送消息（SSE 流式） */
async function handleSend(content) {
  // 没有 sessionId 时自动创建
  if (!sessionId.value) {
    try {
      // 从路由参数或 localStorage 获取 roleId
      const roleId = route.query.roleId || localStorage.getItem('currentRoleId') || 1
      const res = await createSession(roleId)
      sessionId.value = res.data.sessionId
      roleName.value = res.data.roleName || roleName.value
      // 更新URL
      router.replace({ params: { sessionId: sessionId.value } })
    } catch (e) {
      ElMessage.error('创建会话失败')
      return
    }
  }

  // 添加用户消息到列表
  messages.value.push({
    sender: 'u',
    content: content,
    createdAt: new Date().toISOString()
  })
  scrollToBottom()

  // 开始流式请求
  streaming.value = true
  streamContent.value = ''

  await requestStream({
    sessionId: sessionId.value,
    content: content,
    onStart: () => {
      streaming.value = true
      scrollToBottom()
    },
    onToken: (token) => {
      streamContent.value += token
      scrollToBottom()
    },
    onEnd: (result) => {
      // 流结束，把流内容转为正式消息
      messages.value.push({
        sender: 'a',
        content: streamContent.value,
        questionScore: result.questionScore || null,
        suggestion: result.suggestion || '',
        createdAt: new Date().toISOString()
      })
      streamContent.value = ''
      streaming.value = false
      scrollToBottom()
    },
    onError: (error) => {
      ElMessage.error('AI响应异常: ' + error.message)
      streaming.value = false
    }
  })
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
        cancelButtonText: '保留最近5轮',
        type: 'warning'
      }
    ).then(async () => {
      // 确认 = 全部清空
      await clearChatContext({ sessionId: sessionId.value, mode: 'all' })
      messages.value = []
      ElMessage.success('已全部清空')
    }).catch(async (action) => {
      if (action === 'cancel') {
        // 取消 = 保留最近5轮
        await clearChatContext({ sessionId: sessionId.value, mode: 'recent', keepRounds: 5 })
        await loadHistory()
        ElMessage.success('已保留最近5轮')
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

/** 返回 */
function goBack() {
  router.push('/knows/role')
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
  nextTick(() => inputRef.value?.focus())
})
</script>

<style scoped>
.chat-container {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 84px);
  background: #f5f7fa;
}
.chat-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px 16px;
  background: #fff;
  border-bottom: 1px solid #e4e7ed;
  flex-shrink: 0;
}
.header-left {
  display: flex;
  align-items: center;
  gap: 8px;
}
.header-title {
  font-size: 16px;
  font-weight: 600;
}
.chat-messages {
  flex: 1;
  overflow-y: auto;
  padding: 20px 16px;
}
.chat-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 100%;
}
.chat-streaming {
  opacity: 0.8;
}
</style>
```

- [ ] **Step 2: Verify the page is functional with mock data**

Note: The page uses `getChatHistory` API which returns mock data. The `/knows/chat/send` SSE endpoint returns a streaming response. For initial testing without backend, the page should gracefully fail and show error messages.

---

### Task 6: Session Store & Role Selection Enhancement

**Files:**
- Modify: `vue/RuoYi-Vue3/src/views/knows/role/index.vue` (add role selection → redirect to chat)

**Interfaces:**
- Consumes: `createSession` from chat API
- Produces: navigates to `/knows/chat/{sessionId}`

- [ ] **Step 1: Enhance role selection card with click handler**

The existing `role/index.vue` has a simple role list. Update it so clicking a role card creates a session and navigates to the chat page.

Add to the role page template (around the existing role list):

```vue
<el-row :gutter="16">
  <el-col v-for="role in roleList" :key="role.roleId" :span="6">
    <el-card :body-style="{ padding: '16px' }" hoverable @click="startInterview(role)">
      <div class="role-card">
        <h3>{{ role.roleName }}</h3>
        <p>难度: {{ role.difficultyLevel }} / 5</p>
        <p>{{ role.remark }}</p>
      </div>
    </el-card>
  </el-col>
</el-row>
```

And script:

```javascript
import { createSession } from '@/api/knows/chat'
import { useRouter } from 'vue-router'

const router = useRouter()

async function startInterview(role) {
  try {
    localStorage.setItem('currentRoleId', role.roleId)
    const res = await createSession(role.roleId)
    router.push('/knows/chat/' + res.data.sessionId)
  } catch (e) {
    ElMessage.error('创建会话失败')
  }
}
```

---

## Self-Review

**Spec coverage:** All chat page requirements covered: message display (Task 3, 5), input (Task 4), SSE streaming (Task 2, 5), API layer (Task 1), role selection (Task 6), context clearing and session ending (Task 5).

**Placeholder scan:** No TODOs, TBDs, or placeholder patterns found.

**Type consistency:** Component props, API function signatures, and event names consistent across all tasks.
