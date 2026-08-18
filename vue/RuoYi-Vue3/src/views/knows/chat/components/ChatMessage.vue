<template>
  <div class="chat-message" :class="isUser ? 'message-user' : 'message-ai'">
    <div class="message-avatar">
      <el-avatar :size="36" :icon="isUser ? 'User' : 'Headset'" :style="avatarStyle" />
    </div>
    <div class="message-body">
      <div class="message-meta">
        <span class="message-sender">{{ isUser ? '我' : roleName }}</span>
        <span class="message-time">{{ formatTime(createdAt) }}</span>
        <!-- TTS 朗读（浏览器原生 speechSynthesis，仅AI回复，定稿阶段四⑥可选） -->
        <el-button
          v-if="!isUser"
          link
          type="primary"
          size="small"
          class="tts-btn"
          @click="toggleSpeak"
        >{{ speaking ? '停止朗读' : '朗读' }}</el-button>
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
import { ref, computed, onUnmounted } from 'vue'
import { marked } from 'marked'
import { parseTime } from '@/utils/ruoyi'
import { ElMessage } from 'element-plus'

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
  background: isUser.value ? '#165dff' : '#86909c'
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

// ===== TTS 朗读（浏览器原生 speechSynthesis，无后端依赖） =====
const speaking = ref(false)
const canTTS = typeof window !== 'undefined' && 'speechSynthesis' in window

/** 朗读/停止朗读 AI 回复 */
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
  // 优先选择中文语音
  const zhVoice = synth.getVoices().find(v => v.lang && v.lang.toLowerCase().startsWith('zh'))
  if (zhVoice) utter.voice = zhVoice
  utter.rate = 1
  utter.onend = () => { speaking.value = false }
  utter.onerror = () => { speaking.value = false; ElMessage.error('语音朗读失败') }
  synth.speak(utter)
  speaking.value = true
}

// 组件销毁时停止朗读，避免后台继续发声
onUnmounted(() => {
  if (canTTS) {
    window.speechSynthesis.cancel()
  }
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
/* 评分与建议（问题13：架构偏差，是否向候选人展示待产品确认，当前保持现状） */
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
