import request from '@/utils/request'

/** 我的周报列表（按周倒序） */
export function listWeeklyReports(limit = 20) {
  return request({
    url: '/knows/report/list',
    method: 'get',
    params: { limit }
  })
}

/** 周报详情（含 Markdown 报告与本周统计快照） */
export function getWeeklyReport(reportId) {
  return request({
    url: '/knows/report/detail/' + reportId,
    method: 'get'
  })
}

/** 重新生成并重发周报 */
export function regenerateWeeklyReport(reportId) {
  return request({
    url: '/knows/report/regenerate/' + reportId,
    method: 'post',
    timeout: 120000
  })
}
