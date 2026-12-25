/**
 * 校验下载响应：若后端以 200 + JSON 返回业务错误（responseType=blob 时也会落成 Blob），
 * 解析错误信息并抛出，避免把 JSON 文本当成简历/Word 文件保存。
 * @param {*} data 下载接口返回的数据（通常为 Blob）
 * @returns {Promise<*>} 校验通过后的原始数据
 */
export async function ensureDownloadBlob(data) {
  const isBlob = typeof Blob !== 'undefined' && data instanceof Blob
  if (!isBlob) return data
  const type = (data.type || '').toLowerCase()
  if (!type.includes('json')) return data

  let text = ''
  try {
    text = await data.text()
  } catch (e) {
    text = ''
  }
  let payload = null
  try {
    payload = JSON.parse(text)
  } catch (e) {
    payload = null
  }
  const message = (payload && (payload.msg || payload.message)) || '下载失败：服务器返回了异常数据'
  const err = new Error(message)
  if (payload && payload.code !== undefined) {
    err.code = payload.code
    err.status = payload.code
  }
  err.userMessage = message
  throw err
}

export default ensureDownloadBlob
