import { ref, computed, toValue, onBeforeUnmount } from 'vue'
import { recognizeAsr } from '@/api/knows/asr'
import { knowsMessage } from '@/knows-core/feedback'

// recorder-core 必须强引用（vue3 tree-shaking 会优化删除），再引入 WAV 编码引擎
import Recorder from 'recorder-core'
import 'recorder-core/src/engine/wav'
void Recorder

/**
 * 语音录制与识别逻辑（从 ChatInput 原样搬迁）。
 * 音频固定 16k 单声道 16bit WAV；识别成功回调 onRecognized 回填文本。
 */
export function useVoiceRecorder({ sessionId, onRecognized } = {}) {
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
          knowsMessage.error('无法访问麦克风，请使用 Chrome/Edge 浏览器')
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
        knowsMessage.error('录音数据为空，请重试')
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
      const sid = toValue(sessionId)
      if (sid) formData.append('sessionId', sid)
      const res = await recognizeAsr(formData)
      if (res.code === 200) {
        // 识别成功：回填输入框，用户可修改后发送
        onRecognized?.(res.text || '')
        recordState.value = 'recognized'
        knowsMessage.success('语音识别成功，可修改后发送')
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
      knowsMessage.error(msg || '音频格式不符，请重新录音')
    } else if (code === 403) {
      // 配额超限：降级文字，不清输入框历史
      knowsMessage.warning(msg || '今日使用次数已达上限，请改用文字答题')
    } else {
      // 500 ASR失败：降级文字
      knowsMessage.error(msg || '语音识别失败，请重试或改用文字')
    }
  }

  function resetToIdle() {
    recordState.value = 'idle'
    countdown.value = 60
  }

  // 组件销毁时释放录音资源
  onBeforeUnmount(() => {
    if (countdownTimer) { clearInterval(countdownTimer); countdownTimer = null }
    if (rec.value && recordState.value === 'recording') {
      try { rec.value.stop(() => {}) } catch (e) { /* 忽略 */ }
    }
  })

  return { recordState, countdown, voiceTip, toggleRecord, resetToIdle }
}
