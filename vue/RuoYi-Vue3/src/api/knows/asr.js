import request from '@/utils/request'

/**
 * 一句话语音识别（multipart 上传 WAV，回填识别文本）
 * @param {FormData} formData file + sessionId
 */
export function recognizeAsr(formData) {
  return request({
    url: '/knows/asr/recognize',
    method: 'post',
    data: formData,
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}
