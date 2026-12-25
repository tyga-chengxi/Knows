import { ensureDownloadBlob } from '@/utils/blob'
import request from '@/utils/request'
import { saveAs } from 'file-saver'

/**
 * 简历列表（分页，含最新分析摘要）
 * @param {Object} query { pageNum, pageSize, resumeName, analysisStatus }
 */
export function listResume(query) {
  return request({
    url: '/knows/resume/list',
    method: 'get',
    params: query
  })
}

/** 简历详情（含最新分析报告与解析全文） */
export function getResume(resumeId) {
  return request({
    url: '/knows/resume/detail/' + resumeId,
    method: 'get'
  })
}

/**
 * 上传简历并触发分析
 * 返回 { resumeId, analysisId }，前端据 analysisId 轮询分析状态
 * 解析为同步动作（PDF/DOCX 抽取），超时放宽到 60s
 */
export function uploadResume(formData) {
  return request({
    url: '/knows/resume/upload',
    method: 'post',
    headers: { 'Content-Type': 'multipart/form-data' },
    timeout: 60000,
    data: formData
  })
}

/** 换方向/JD 重新分析（新建分析任务，保留历史报告） */
export function reanalyzeResume(resumeId, data) {
  return request({
    url: '/knows/resume/analyze/' + resumeId,
    method: 'post',
    data: data
  })
}

/** 分析结果查询（2s 轮询：status 0解析中 1已生成 2失败） */
export function getResumeAnalysis(analysisId) {
  return request({
    url: '/knows/resume/analysis/' + analysisId,
    method: 'get'
  })
}

/** 重试失败的分析 */
export function retryResumeAnalysis(analysisId) {
  return request({
    url: '/knows/resume/analysis/' + analysisId + '/retry',
    method: 'post'
  })
}

/** 修改简历名称 */
export function updateResume(data) {
  return request({
    url: '/knows/resume',
    method: 'put',
    data: data
  })
}

/** 删除简历（逻辑删简历与分析，并物理删除原文件） */
export function delResume(resumeId) {
  return request({
    url: '/knows/resume/' + resumeId,
    method: 'delete'
  })
}

/** 下载简历原文件（后端鉴权后流式返回，不暴露磁盘路径） */
export function downloadResume(resumeId, filename) {
  return request({
    url: '/knows/resume/download/' + resumeId,
    method: 'get',
    responseType: 'blob',
    timeout: 60000
  }).then(async (data) => {
    const blob = await ensureDownloadBlob(data)
    saveAs(blob instanceof Blob ? blob : new Blob([blob]), filename)
  })
}
