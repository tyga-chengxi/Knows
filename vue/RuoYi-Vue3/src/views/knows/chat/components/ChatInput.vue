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
