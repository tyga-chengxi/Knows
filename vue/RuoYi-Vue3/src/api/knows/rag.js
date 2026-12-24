import request from '@/utils/request'

/**
 * 运行检索评测（只检索不生成，秒级返回）
 * @param {Object} data { topN, candidateLimit, useRerank, saveReport }
 *   candidateLimit ≤ 0 表示不限窗口，可复现"改造前"的不限候选行为，用于基线对照
 */
export function runRagEval(data) {
  return request({
    url: '/knows/rag/eval',
    method: 'post',
    timeout: 120000,
    data: data
  })
}

/** 评测默认配置（候选窗口等服务端配置项） */
export function getRagEvalConfig() {
  return request({
    url: '/knows/rag/eval/config',
    method: 'get'
  })
}

/** 历史评测报表 */
export function listRagEvalReports(limit = 20) {
  return request({
    url: '/knows/rag/reports',
    method: 'get',
    params: { limit }
  })
}
