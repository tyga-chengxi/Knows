<template>
  <!-- 语音按钮：录音中变色 + 倒计时（knows:asr:recognize 权限控制，角色4只读访客不显示） -->
  <el-tooltip v-hasPermi="['knows:asr:recognize']" :content="voiceTip" placement="top">
    <button
      type="button"
      class="voice-btn knows-touch-target"
      :class="{ 'is-recording': recordState === 'recording' }"
      :disabled="disabled || recordState === 'uploading'"
      :aria-label="voiceTip"
      @click="$emit('toggle')"
    >
      <span class="voice-visual">
        <KnowsIcon :name="recordState === 'recording' ? 'stopwatch' : 'mic'" :size="18" />
      </span>
      <span v-if="recordState === 'recording'" class="countdown">{{ countdown }}</span>
      <span v-if="recordState === 'recording'" class="record-dot" aria-hidden="true" />
    </button>
  </el-tooltip>
</template>

<script setup>
import KnowsIcon from '@/components/KnowsIcon/index.vue'

defineProps({
  disabled: { type: Boolean, default: false },
  recordState: { type: String, default: 'idle' },
  countdown: { type: Number, default: 60 },
  voiceTip: { type: String, default: '语音输入' }
})

defineEmits(['toggle'])
</script>

<style scoped lang="scss">
.voice-btn {
  position: relative;
  display: inline-flex; align-items: center; justify-content: center; gap: var(--knows-space-1);
  min-width: var(--knows-touch-min); min-height: var(--knows-touch-min);
  padding: var(--knows-space-1); border: 0; background: transparent; cursor: pointer;
  color: var(--knows-color-primary); font-family: var(--knows-font-family-base);
  &:disabled { cursor: not-allowed; opacity: 0.55; }
}
.voice-visual {
  display: inline-flex; align-items: center; justify-content: center;
  width: 36px; height: 36px; border-radius: var(--knows-radius-circle);
  background: var(--knows-surface-muted); border: 1px solid var(--knows-border-subtle);
  transition: background-color var(--knows-duration-base) var(--knows-ease-standard),
    border-color var(--knows-duration-base) var(--knows-ease-standard);
}
.voice-btn:hover:not(:disabled) .voice-visual {
  background: var(--knows-color-primary-soft);
  border-color: var(--knows-color-primary-border);
}
.voice-btn.is-recording .voice-visual {
  background: var(--knows-color-danger-soft);
  border-color: var(--knows-color-danger);
  color: var(--knows-color-danger-ink);
}
.countdown {
  font-size: var(--knows-font-xs); font-variant-numeric: tabular-nums;
  color: var(--knows-color-danger-ink);
}
.record-dot {
  position: absolute; top: var(--knows-space-1); right: var(--knows-space-1);
  width: 6px; height: 6px; border-radius: var(--knows-radius-circle);
  background: var(--knows-color-accent);
  animation: knows-voice-breathe 1.2s ease-in-out infinite;
}
@keyframes knows-voice-breathe {
  50% { opacity: 0.35; transform: scale(0.8); }
}
@media (prefers-reduced-motion: reduce) {
  .record-dot { animation: none; }
}
</style>
