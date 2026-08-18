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
        <!-- 语音按钮：录音中变色 + 倒计时（knows:asr:recognize 权限控制，角色4只读访客不显示） -->
        <el-tooltip v-hasPermi="['knows:asr:recognize']" :content="voiceTip" placement="top">
          <el-button
            class="mic-btn"
            :class="{ 'is-recording': recordState === 'recording' }"
            :icon="recordState === 'recording' ? Stopwatch : Microphone"
            circle
            :loading="recordState === 'uploading'"
            :disabled="disabled"
            @click="toggleRecord"
          >
            <span v-if="recordState === 'recording'" class="countdown">{{ countdown }}</span>
          </el-button>
        </el-tooltip>
      </div>
      <div class="actions-right">
        <el-button class="send-btn" :disabled="!text.trim() || disabled" @click="handleSend">
          <el-icon style="margin-right:4px"><Promotion /></el-icon>
          发送
        </el-button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref, computed, onBeforeUnmount } from 'vue'
import { Microphone, Stopwatch, Promotion } from '@element-plus/icons-vue'
import { recognizeAsr } from '@/api/knows/asr'
import { ElMessage } from 'element-plus'

// recorder-core 必须强引用（vue3 tree-shaking 会优化删除），再引入 WAV 编码引擎
import Recorder from 'recorder-core'
import 'recorder-core/src/engine/wav'
void Recorder

const props = defineProps({
  disabled: { type: Boolean, default: false },
  sessionId: { type: String, default: '' }
})

const emit = defineEmits(['send'])

const text = ref('')
const inputRef = ref(null)
const rec = ref(null)
const recordState = ref('idle') // idle → recording → uploading → recognized → idle
const countdown = ref(60)
let countdownTimer = null

const voiceTip = computed(() => {
  if (recordState.value === 'recording') return '录音中，点击停止'
  if (recordState.value === 'uploading') return '识别中...'
  return '语音输入'
})

/** 录音参数：16k/单声道/16bit WAV */
const REC_OPTIONS = {
  type: 'wav',
  sampleRate: 16000,
  bitRate: 16,
  // 录音实时回调：更新倒计时
  onProcess: function (buffers, powerLevel, bufferDuration) {
    const remain = Math.max(0, 60 - Math.floor(bufferDuration / 1000))
    countdown.value = remain
    // 达到 60 秒自动停止
    if (remain <= 0) {
      stopRecord()
    }
  }
}

/** 录音按钮：idle 开始录音 / recording 停止并识别 */
function toggleRecord() {
  if (recordState.value === 'recording') {
    stopRecord()
    return
  }
  if (recordState.value === 'uploading') return
  startRecord()
}

/** 开始录音（先 open 麦克风授权再 start） */
function startRecord() {
  if (recordState.value !== 'idle') return
  // 第一次先创建 Recorder 并打开麦克风，避免延迟
  if (!rec.value) {
    rec.value = Recorder(REC_OPTIONS)
    rec.value.open(
      () => {
        doStart()
      },
      () => {
        ElMessage.error('无法访问麦克风，请使用 Chrome/Edge 浏览器')
        resetToIdle()
      }
    )
  } else {
    doStart()
  }
}

function doStart() {
  recordState.value = 'recording'
  countdown.value = 60
  rec.value.start()
}

/** 停止录音并上传识别 */
function stopRecord() {
  if (recordState.value !== 'recording') return
  const current = rec.value
  recordState.value = 'uploading'
  countdown.value = 0
  if (countdownTimer) { clearInterval(countdownTimer); countdownTimer = null }
  // stop 回调拿到 WAV Blob
  current.stop((blob, duration) => {
    if (!blob || blob.size === 0) {
      ElMessage.error('录音数据为空，请重试')
      resetToIdle()
      return
    }
    uploadBlob(blob)
  })
}

/** 上传识别 */
async function uploadBlob(blob) {
  try {
    const formData = new FormData()
    formData.append('file', blob, 'audio.wav')
    if (props.sessionId) formData.append('sessionId', props.sessionId)
    const res = await recognizeAsr(formData)
    if (res.code === 200) {
      // 识别成功：回填输入框，用户可修改后发送
      text.value = res.text || ''
      recordState.value = 'recognized'
      ElMessage.success('语音识别成功，可修改后发送')
      inputRef.value?.focus()
    } else {
      handleError(res.code, res.msg)
    }
  } catch (e) {
    handleError(e?.response?.data?.code, e?.response?.data?.msg || e?.message || '语音识别失败')
  } finally {
    // 回到 idle，等待下一次录音
    setTimeout(() => { resetToIdle() }, 300)
  }
}

/** 错误处理：400 提示重录；403/500 降级文字 */
function handleError(code, msg) {
  if (code === 400) {
    // 格式错误：提示重录
    ElMessage.error(msg || '音频格式不符，请重新录音')
  } else if (code === 403) {
    // 配额超限：降级文字，不清输入框历史
    ElMessage.warning(msg || '今日使用次数已达上限，请改用文字答题')
  } else {
    // 500 ASR失败：降级文字
    ElMessage.error(msg || '语音识别失败，请重试或改用文字')
  }
}

function resetToIdle() {
  recordState.value = 'idle'
  countdown.value = 60
}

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

// 组件销毁时释放录音资源
onBeforeUnmount(() => {
  if (countdownTimer) { clearInterval(countdownTimer); countdownTimer = null }
  if (rec.value && recordState.value === 'recording') {
    try { rec.value.stop(() => {}) } catch (e) { /* 忽略 */ }
  }
})
</script>

<style scoped lang="scss">
.chat-input {
  padding: 12px 24px 16px;
  background: #fff;
  border-top: 1px solid #e5e6eb;
}

/* 输入框圆角容器 */
.input-wrapper {
  margin-bottom: 10px;
  padding: 4px;
  background: #fff;
  border: 1px solid #e5e6eb;
  border-radius: 12px;
  transition: border-color .2s ease;

  &:focus-within {
    border-color: #165dff;
  }

  :deep(.el-textarea__inner) {
    border: none;
    box-shadow: none;
    background: transparent;
    border-radius: 8px;
    padding: 10px 12px;
    font-size: 14px;
    line-height: 1.7;
    color: #1d2129;
    resize: none;

    &::placeholder {
      color: #86909c;
    }
  }
}

.input-actions {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.actions-left,
.actions-right {
  display: flex;
  align-items: center;
  gap: 8px;
}

/* 麦克风：圆形浅灰悬浮按钮 */
.mic-btn {
  width: 36px;
  height: 36px;
  border: none;
  --el-button-bg-color: #f2f3f5;
  --el-button-border-color: #f2f3f5;
  --el-button-text-color: #165dff;
  --el-button-hover-bg-color: #e8f3ff;
  --el-button-hover-border-color: #e8f3ff;
  --el-button-hover-text-color: #165dff;
  --el-button-active-bg-color: #e8f3ff;
  --el-button-active-border-color: #e8f3ff;
}
.mic-btn.is-recording {
  --el-button-bg-color: #f53f3f;
  --el-button-border-color: #f53f3f;
  --el-button-text-color: #fff;
  --el-button-hover-bg-color: #f53f3f;
  --el-button-hover-border-color: #f53f3f;
  --el-button-hover-text-color: #fff;
}
.countdown {
  margin-left: 2px;
  font-size: 12px;
}

/* 发送按钮：品牌主色 */
.send-btn {
  border-radius: 8px;
  font-weight: 500;
  --el-button-bg-color: #165dff;
  --el-button-border-color: #165dff;
  --el-button-text-color: #fff;
  --el-button-hover-bg-color: #367bff;
  --el-button-hover-border-color: #367bff;
  --el-button-hover-text-color: #fff;
  --el-button-active-bg-color: #0e4fd4;
  --el-button-active-border-color: #0e4fd4;
  --el-button-disabled-bg-color: #a0cfff;
  --el-button-disabled-border-color: #a0cfff;
  --el-button-disabled-text-color: #fff;
}
</style>
