import request from '@/utils/request'

/** 用户端 - 可选面试官（按职业过滤） */
export function listAvailableInterviewers(careerId) {
  return request({
    url: '/knows/interviewer/available',
    method: 'get',
    params: { careerId: careerId }
  })
}

/** 管理端 - 分页查询面试官列表 */
export function listInterviewer(query) {
  return request({
    url: '/knows/interviewer/list',
    method: 'get',
    params: query
  })
}

/** 查询面试官详情 */
export function getInterviewer(id) {
  return request({
    url: '/knows/interviewer/' + id,
    method: 'get'
  })
}

/** 新增面试官 */
export function addInterviewer(data) {
  return request({
    url: '/knows/interviewer',
    method: 'post',
    data: data
  })
}

/** 修改面试官 */
export function updateInterviewer(data) {
  return request({
    url: '/knows/interviewer',
    method: 'put',
    data: data
  })
}

/** 删除面试官 */
export function delInterviewer(id) {
  return request({
    url: '/knows/interviewer/' + id,
    method: 'delete'
  })
}

/** 启禁切换 */
export function changeInterviewerStatus(data) {
  return request({
    url: '/knows/interviewer/changeStatus',
    method: 'put',
    data: data
  })
}
