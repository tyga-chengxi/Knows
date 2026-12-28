<template>
  <div class="chat-input">
    <div class="input-wrapper">
      <el-input
        ref="inputRef"
        v-model="text"
        type="textarea"
        :autosize="{ minRows: 1, maxRows: 4 }"
        :disabled="disabled"
        placeholder="输入你的回答，Enter 发送，Shift+Enter 换行"
        @keydown.enter.prevent="handleEnter"
        resize="none"
      />
    </div>
    <div class="input-actions">
      <div class="actions-left">
        <VoiceButton
          :disabled="disabled"
          :record-state="recordState"
          :countdown="countdown"
          :voice-tip="voiceTip"
          @toggle="toggleRecord"
        />
      </div>
      <div class="actions-right">
        <KnowsButton
          type="primary"
          icon="send"
          class="send-btn knows-touch-target-mobile"
          :disabled="!text.trim() || disabled"
          @click="handleSend"
        >发送</KnowsButton>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import KnowsButton from '@/components/KnowsUI/KnowsButton.vue'
import VoiceButton from './VoiceButton.vue'
import { useVoiceRecorder } from '../useVoiceRecorder'

const props = defineProps({
  disabled: { type: Boolean, default: false },
  sessionId: { type: String, default: '' }
})

const emit = defineEmits(['send'])

const text = ref('')
const inputRef = ref(null)

const { recordState, countdown, voiceTip, toggleRecord, resetToIdle } = useVoiceRecorder({
  sessionId: () => props.sessionId,
  onRecognized: (value) => {
    text.value = value
    inputRef.value?.focus()
  }
})

function handleEnter(e) {
  if (e.shiftKey) return
  e.preventDefault()
  handleSend()
}

function handleSend() {
  const content = text.value.trim()
  if (!content || props.disabled) return
  emit('send', content)
  text.value = ''
  // 发送后回到初始态
  resetToIdle()
}

/** 从外部设置输入框焦点 */
function focus() {
  inputRef.value?.focus()
}

defineExpose({ focus })
</script>

<style scoped lang="scss">
.chat-input {
  flex-shrink: 0;
  padding: var(--knows-space-3) var(--knows-space-5) calc(var(--knows-space-4) + var(--knows-safe-bottom));
  background: var(--knows-surface);
  border-top: 1px solid var(--knows-border-subtle);
}

.input-wrapper {
  padding: var(--knows-space-1) var(--knows-space-3);
  background: var(--knows-surface);
  border: 1px solid var(--knows-border-subtle);
  border-radius: var(--knows-radius-xl);
  transition: border-color var(--knows-duration-base) var(--knows-ease-standard);
  &:focus-within { border-color: var(--knows-color-primary); }

  :deep(.el-textarea__inner) {
    border: none; box-shadow: none; background: transparent;
    border-radius: var(--knows-radius-sm);
    padding: var(--knows-space-3) var(--knows-space-1);
    font-family: var(--knows-font-family-base);
    font-size: var(--knows-font-base); line-height: var(--knows-line-height-relaxed);
    color: var(--knows-text-primary); resize: none;
    &::placeholder { color: var(--knows-text-placeholder); }
  }
}

.input-actions {
  display: flex; justify-content: space-between; align-items: center;
  margin-top: var(--knows-space-2);
}
.actions-left, .actions-right { display: flex; align-items: center; gap: var(--knows-space-2); }
.send-btn { font-weight: var(--knows-font-weight-medium); }

@media (max-width: 767px) {
  .chat-input { padding-left: var(--knows-space-3); padding-right: var(--knows-space-3); }
}
</style>
