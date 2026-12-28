<template>
  <div class="chat-message" :class="[isUser ? 'message-user' : 'message-ai', { 'message-muted': isChitchat }]">
    <div class="message-avatar">
      <KnowsIcon :name="isUser ? 'user' : 'ai'" :size="18" />
    </div>
    <div class="message-body">
      <div class="message-meta">
        <span class="message-sender">{{ isUser ? '我' : roleName }}</span>
        <KnowsChip
          v-if="intentMeta"
          :tone="intentMeta.tone"
          size="sm"
          class="intent-tag"
        >{{ intentMeta.label }}</KnowsChip>
        <span class="message-time">{{ formatTime(createdAt) }}</span>
        <KnowsButton
          v-if="!isUser && content"
          type="text"
          size="sm"
          icon="speaker"
          class="tts-btn"
          :aria-label="speaking ? '停止朗读' : '朗读'"
          @click="toggleSpeak"
        >{{ speaking ? '停止朗读' : '朗读' }}</KnowsButton>
      </div>
      <div v-if="content" class="message-content" v-html="renderedContent"></div>
      <div v-if="!isUser && citations.length" class="message-citations">
        <button type="button" class="citations-toggle" :aria-expanded="citationsOpen" @click="citationsOpen = !citationsOpen">
          <KnowsIcon :name="citationsOpen ? 'chevron-down' : 'chevron-right'" :size="14" />
          <span>引用参考 ({{ citations.length }})</span>
        </button>
        <div v-if="citationsOpen" class="citations-list">
          <KnowsChip
            v-for="(item, idx) in citations"
            :key="item.chunkId ?? item.docId ?? idx"
            tone="info"
            size="sm"
            class="citation-chip"
          >《{{ item.title || item.source || ('片段 #' + (item.chunkIndex ?? idx + 1)) }}》</KnowsChip>
        </div>
      </div>
      <div v-if="!isUser && failed" class="message-failed">
        <span class="failed-text">
          {{ errorMessage || '生成中断' }}<template v-if="errorCode"> ({{ errorCode }})</template>
        </span>
        <slot name="retry" />
      </div>
      <div v-if="!isUser && questionScore" class="message-score">
        <KnowsChip :tone="scoreTone" size="sm">评分: {{ questionScore }}/10</KnowsChip>
        <span v-if="suggestion" class="message-suggestion">{{ suggestion }}</span>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onUnmounted } from 'vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import KnowsChip from '@/components/KnowsUI/KnowsChip.vue'
import KnowsIcon from '@/components/KnowsIcon/index.vue'
import { knowsMessage } from '@/knows-core/feedback'
import { renderSafeMarkdown } from '@/utils/sanitize'
import { parseTime } from '@/utils/ruoyi'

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
  SKIP: { label: '已跳过本题', tone: 'neutral' },
  REASK: { label: '重新提问', tone: 'warning' },
  HINT: { label: '请求提示', tone: 'warning' },
  CHITCHAT: { label: '闲聊（不计入面试）', tone: 'info' },
  END: { label: '已请求结束面试', tone: 'danger' },
}

const intentMeta = computed(() => INTENT_META[props.intent] || null)
const renderedContent = computed(() => (props.content ? renderSafeMarkdown(props.content) : ''))

const scoreTone = computed(() => {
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
    knowsMessage.warning('当前浏览器不支持语音朗读，建议使用 Chrome/Edge')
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
  utter.onerror = () => { speaking.value = false; knowsMessage.error('语音朗读失败') }
  synth.speak(utter)
  speaking.value = true
}

onUnmounted(() => {
  if (canTTS) window.speechSynthesis.cancel()
})
</script>

<style scoped lang="scss">
.chat-message {
  display: flex; gap: var(--knows-space-3);
  margin-bottom: var(--knows-space-6); max-width: 85%;
}
.message-user { flex-direction: row-reverse; margin-left: auto; }
.message-ai { margin-right: auto; }
.message-avatar {
  display: inline-flex; flex: none; align-items: center; justify-content: center;
  width: 32px; height: 32px; border-radius: var(--knows-radius-circle);
  background: var(--knows-surface-muted); color: var(--knows-text-secondary);
  border: 1px solid var(--knows-border-subtle);
}
.message-user .message-avatar {
  background: var(--knows-color-primary-soft); color: var(--knows-color-primary);
  border-color: var(--knows-color-primary-border);
}
.message-body {
  min-width: 0; max-width: 640px; padding: var(--knows-space-3) var(--knows-space-4);
  background: var(--knows-surface); border: 1px solid var(--knows-border-subtle);
  border-radius: var(--knows-radius-lg);
}
.message-user .message-body {
  background: var(--knows-color-primary-soft);
  border-color: var(--knows-color-primary-border);
}
.message-meta {
  display: flex; flex-wrap: wrap; align-items: center; gap: var(--knows-space-2);
  margin-bottom: var(--knows-space-2);
}
.message-sender {
  font-size: var(--knows-font-sm); font-weight: var(--knows-font-weight-semibold);
  color: var(--knows-text-primary);
}
.message-time { font-size: var(--knows-font-xs); color: var(--knows-text-tertiary); }
.tts-btn { margin-left: auto; }
.message-muted .message-body { opacity: 0.78; }
.message-content {
  font-size: var(--knows-font-base); line-height: var(--knows-line-height-relaxed);
  word-break: break-word; color: var(--knows-text-regular);
}
.message-user .message-content { color: var(--knows-text-primary); }
.message-content :deep(pre) {
  background: var(--knows-surface-subtle); border: 1px solid var(--knows-border-subtle);
  border-radius: var(--knows-radius-sm); padding: var(--knows-space-3);
  overflow-x: auto; font-size: var(--knows-font-sm);
}
.message-content :deep(code) {
  font-family: var(--knows-font-family-mono);
}
.message-content :deep(p) { margin: var(--knows-space-2) 0; }
.message-citations { margin-top: var(--knows-space-2); }
.citations-toggle {
  display: inline-flex; align-items: center; gap: var(--knows-space-1);
  min-height: var(--knows-touch-min); border: 0; background: transparent;
  padding: 0 var(--knows-space-1); color: var(--knows-color-primary);
  font-size: var(--knows-font-xs); cursor: pointer;
}
.citations-list {
  margin-top: var(--knows-space-1); display: flex; flex-wrap: wrap; gap: var(--knows-space-2);
}
.citation-chip { max-width: 240px; }
.message-failed {
  margin-top: var(--knows-space-2); display: flex; align-items: center; justify-content: space-between;
  gap: var(--knows-space-2); padding: var(--knows-space-2) var(--knows-space-3);
  border-radius: var(--knows-radius-sm);
  background: var(--knows-color-danger-soft); color: var(--knows-color-danger-ink);
  font-size: var(--knows-font-xs);
}
.message-score {
  margin-top: var(--knows-space-3); display: flex; align-items: center;
  gap: var(--knows-space-2); flex-wrap: wrap;
}
.message-suggestion { font-size: var(--knows-font-xs); color: var(--knows-text-tertiary); }

@media (max-width: 767px) {
  .chat-message { max-width: 100%; }
  .message-body { max-width: none; }
}
</style>
