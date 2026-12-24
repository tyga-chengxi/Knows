import request from '@/utils/request'

/**
 * 投递日志列表（分页）
 * @param {Object} query { pageNum, pageSize, companyName, positionName, status, channel, resumeId, beginDate, endDate }
 */
export function listApplication(query) {
  return request({
    url: '/knows/application/list',
    method: 'get',
    params: query
  })
}

/** 投递记录详情 */
export function getApplication(applicationId) {
  return request({
    url: '/knows/application/detail/' + applicationId,
    method: 'get'
  })
}

/** 进度时间线（状态变更事件 + 手动备注） */
export function listApplicationEvents(applicationId) {
  return request({
    url: '/knows/application/events/' + applicationId,
    method: 'get'
  })
}

/** 统计看板（漏斗/渠道/近6月投递量/待跟进） */
export function applicationStats() {
  return request({
    url: '/knows/application/stats',
    method: 'get'
  })
}

/** 新增投递记录（自动写入创建事件） */
export function addApplication(data) {
  return request({
    url: '/knows/application',
    method: 'post',
    data: data
  })
}

/** 修改投递记录（状态变更自动写入流转事件，备注取 eventNote） */
export function updateApplication(data) {
  return request({
    url: '/knows/application',
    method: 'put',
    data: data
  })
}

/** 删除投递记录（逻辑删记录与其事件） */
export function delApplication(applicationId) {
  return request({
    url: '/knows/application/' + applicationId,
    method: 'delete'
  })
}

/** 手动补记进度备注 */
export function addApplicationEvent(data) {
  return request({
    url: '/knows/application/event',
    method: 'post',
    data: data
  })
}
