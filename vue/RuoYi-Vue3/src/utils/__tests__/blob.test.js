// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { ensureDownloadBlob } from '@/utils/blob'

describe('ensureDownloadBlob', () => {
  it('放行正常二进制 Blob 与原始数据', async () => {
    const docx = new Blob(['PK-docx-bytes'], { type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document' })
    await expect(ensureDownloadBlob(docx)).resolves.toBe(docx)

    const raw = { ok: true }
    await expect(ensureDownloadBlob(raw)).resolves.toBe(raw)
    await expect(ensureDownloadBlob(null)).resolves.toBeNull()
  })

  it('拦截 JSON 错误 Blob 并抛出后端消息与业务码', async () => {
    const errorBlob = new Blob([JSON.stringify({ code: 500, msg: '导出失败：会话不存在' })], {
      type: 'application/json;charset=UTF-8'
    })
    await expect(ensureDownloadBlob(errorBlob)).rejects.toMatchObject({
      message: '导出失败：会话不存在',
      userMessage: '导出失败：会话不存在',
      code: 500,
      status: 500
    })
  })

  it('JSON Blob 无 msg 时使用默认提示，非法 JSON 也按异常拦截', async () => {
    const noMsg = new Blob([JSON.stringify({ code: 403 })], { type: 'application/json' })
    await expect(ensureDownloadBlob(noMsg)).rejects.toThrow('下载失败：服务器返回了异常数据')

    const broken = new Blob(['not-json'], { type: 'application/json' })
    await expect(ensureDownloadBlob(broken)).rejects.toThrow('下载失败：服务器返回了异常数据')
  })
})
