import { ensureDownloadBlob } from '@/utils/blob'
import request from '@/utils/request'
import { saveAs } from 'file-saver'

/** 创建会话（三步向导：职业 × 难度 × 面试官） */
export function createSession(data) {
  return request({
    url: '/knows/session/create',
    method: 'post',
    data: data
  })
}

/**
 * 历史会话列表（分页，复盘入口，行级数据过滤在后端）
 * @param {Object} params { pageNum, pageSize, status } status 空=全部 / 0进行中 / 1已结束 / 2已归档
 */
export function listSessions(params) {
  return request({
    url: '/knows/session/list',
    method: 'get',
    params: params
  })
}

/** 复盘详情（会话信息 + 全量打分问答 + 异步总结状态） */
export function getSessionReview(sessionId) {
  return request({
    url: '/knows/session/review/' + sessionId,
    method: 'get'
  })
}

/** 重试异步复盘总结（结束接口已立即返回；评价生成失败后手动触发） */
export function retrySummary(sessionId) {
  return request({
    url: '/knows/session/retrySummary/' + sessionId,
    method: 'post'
  })
}

/**
 * Word 全量导出（固定结构，无知识库附件/热词）
 * @param {string} sessionId 会话ID
 * @param {string} filename 保存文件名（如 面试复盘-xxx.docx）
 */
export function exportSessionWord(sessionId, filename) {
  return request({
    url: '/knows/session/export/' + sessionId,
    method: 'get',
    responseType: 'blob',
    timeout: 60000
  }).then(async (data) => {
    const blob = await ensureDownloadBlob(data)
    saveAs(blob instanceof Blob ? blob : new Blob([blob]), filename)
  })
}
