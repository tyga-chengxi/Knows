import request from '@/utils/request'

/** 用户端 - 可选职业列表 */
export function listAvailableCareers() {
  return request({
    url: '/knows/career/available',
    method: 'get'
  })
}

/** 管理端 - 分页查询职业列表 */
export function listCareer(query) {
  return request({
    url: '/knows/career/list',
    method: 'get',
    params: query
  })
}

/** 查询职业详情 */
export function getCareer(careerId) {
  return request({
    url: '/knows/career/detail/' + careerId,
    method: 'get'
  })
}

/** 新增职业 */
export function addCareer(data) {
  return request({
    url: '/knows/career',
    method: 'post',
    data: data
  })
}

/** 修改职业 */
export function updateCareer(data) {
  return request({
    url: '/knows/career',
    method: 'put',
    data: data
  })
}

/** 删除职业（级联删面试官/模板，进行中会话拦截） */
export function delCareer(careerId) {
  return request({
    url: '/knows/career/' + careerId,
    method: 'delete'
  })
}

/** 启禁切换 */
export function changeCareerStatus(data) {
  return request({
    url: '/knows/career/changeStatus',
    method: 'put',
    data: data
  })
}
