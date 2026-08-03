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
