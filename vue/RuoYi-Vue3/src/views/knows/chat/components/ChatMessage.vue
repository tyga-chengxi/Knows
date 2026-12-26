<template>
  <div class="chat-message" :class="[isUser ? 'message-user' : 'message-ai', { 'message-muted': isChitchat }]">
    <div class="message-avatar">
      <el-avatar :size="36" :icon="isUser ? 'User' : 'Headset'" :style="avatarStyle" />
    </div>
    <div class="message-body">
      <div class="message-meta">
        <span class="message-sender">{{ isUser ? '我' : roleName }}</span>
        <el-tag
          v-if="intentMeta"
          :type="intentMeta.type"
          size="small"
          effect="plain"
          class="intent-tag"
        >{{ intentMeta.label }}</el-tag>
        <span class="message-time">{{ formatTime(createdAt) }}</span>
        <el-button
          v-if="!isUser && content"
          link
          type="primary"
          size="small"
          class="tts-btn"
          @click="toggleSpeak"
        >{{ speaking ? '停止朗读' : '朗读' }}</el-button>
      </div>
      <div v-if="content" class="message-content" v-html="renderedContent"></div>
      <div v-if="!isUser && citations.length" class="message-citations">
        <button type="button" class="citations-toggle" @click="citationsOpen = !citationsOpen">
          <span>{{ citationsOpen ? '▾' : '▸' }} 引用参考 ({{ citations.length }})</span>
        </button>
        <div v-if="citationsOpen" class="citations-list">
          <el-tag
            v-for="(item, idx) in citations"
            :key="item.chunkId ?? item.docId ?? idx"
            size="small"
            effect="plain"
            type="info"
            class="citation-chip"
          >《{{ item.title || item.source || ('片段 #' + (item.chunkIndex ?? idx + 1)) }}》</el-tag>
        </div>
      </div>
      <div v-if="!isUser && failed" class="message-failed">
        <span class="failed-text">
          {{ errorMessage || '生成中断' }}<template v-if="errorCode"> ({{ errorCode }})</template>
        </span>
        <slot name="retry" />
      </div>
      <div v-if="!isUser && questionScore" class="message-score">
        <el-tag :type="scoreType" size="small">评分: {{ questionScore }}/10</el-tag>
        <span v-if="suggestion" class="message-suggestion">{{ suggestion }}</span>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onUnmounted } from 'vue'
import { renderSafeMarkdown } from '@/utils/sanitize'
import { parseTime } from '@/utils/ruoyi'
import { ElMessage } from 'element-plus'

const props = defineProps({
  sender: { type: String, required: true }, // 'u' | 'a'
  content: { type: String, default: '' },
  createdAt: { type: [String, Number, Date], default: '' },
  questionScore: { type: Number, default: null },
  suggestion: { type: String, default: '' },
  roleName: { type: String, default: 'AI面试官' },
  intent: { type: String, default: '' },
  citations: { type: Array, default: () => [] },
  failed: { type: Boolean, default: false },
  errorCode: { type: String, default: '' },
  errorMessage: { type: String, default: '' },
})

const isUser = computed(() => props.sender === 'u')
const isChitchat = computed(() => props.intent === 'CHITCHAT')
const citationsOpen = ref(false)

const INTENT_META = {
  SKIP: { label: '已跳过本题', type: 'info' },
  REASK: { label: '重新提问', type: 'warning' },
  HINT: { label: '请求提示', type: 'warning' },
  CHITCHAT: { label: '闲聊（不计入面试）', type: 'info' },
  END: { label: '已请求结束面试', type: 'danger' },
}

const intentMeta = computed(() => INTENT_META[props.intent] || null)
const avatarStyle = computed(() => ({ background: isUser.value ? '#165dff' : '#86909c' }))
const renderedContent = computed(() => (props.content ? renderSafeMarkdown(props.content) : ''))

const scoreType = computed(() => {
  if (!props.questionScore) return 'info'
  if (props.questionScore >= 8) return 'success'
  if (props.questionScore >= 5) return 'warning'
  return 'danger'
})

function formatTime(time) {
  return time ? parseTime(time, '{h}:{i}') : ''
}

const speaking = ref(false)
const canTTS = typeof window !== 'undefined' && 'speechSynthesis' in window

function toggleSpeak() {
  if (!canTTS) {
    ElMessage.warning('当前浏览器不支持语音朗读，建议使用 Chrome/Edge')
    return
  }
  const synth = window.speechSynthesis
  if (speaking.value) {
    synth.cancel()
    speaking.value = false
    return
  }
  if (!props.content) return
  const utter = new SpeechSynthesisUtterance(props.content)
  utter.lang = 'zh-CN'
  const zhVoice = synth.getVoices().find((v) => v.lang && v.lang.toLowerCase().startsWith('zh'))
  if (zhVoice) utter.voice = zhVoice
  utter.rate = 1
  utter.onend = () => { speaking.value = false }
  utter.onerror = () => { speaking.value = false; ElMessage.error('语音朗读失败') }
  synth.speak(utter)
  speaking.value = true
}

onUnmounted(() => {
  if (canTTS) window.speechSynthesis.cancel()
})
</script>

<style scoped lang="scss">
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
  max-width: 640px;
  background: #f2f3f5;
  border-radius: 12px;
  padding: 12px 16px;
}
.message-user .message-body {
  background: #e8f3ff;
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
  color: #1d2129;
}
.message-time {
  font-size: 11px;
  color: #86909c;
}
.intent-tag {
  margin-right: 2px;
}
.message-muted .message-body {
  opacity: 0.72;
}
.message-content {
  font-size: 14px;
  line-height: 1.7;
  word-break: break-word;
  color: #4e5969;
}
.message-user .message-content {
  color: #1d2129;
}
.message-content :deep(pre) {
  background: #fff;
  border: 1px solid #e5e6eb;
  border-radius: 8px;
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
.message-citations {
  margin-top: 8px;
}
.citations-toggle {
  border: none;
  background: transparent;
  padding: 0;
  font-size: 12px;
  color: var(--el-color-primary);
  cursor: pointer;
}
.citations-list {
  margin-top: 6px;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.citation-chip {
  max-width: 240px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.message-failed {
  margin-top: 8px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--el-color-danger-light-9);
  color: var(--el-color-danger);
  font-size: 12px;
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
  color: #86909c;
}
</style>
