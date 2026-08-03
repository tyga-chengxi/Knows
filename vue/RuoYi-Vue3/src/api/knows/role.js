import request from '@/utils/request'

/** 用户端 - 可用面试官列表 */
export function listAvailableRoles() {
  return request({
    url: '/knows/role/available',
    method: 'get'
  })
}

/** 管理端 - 分页查询面试官列表 */
export function listKnowsRole(query) {
  return request({
    url: '/knows/role/list',
    method: 'get',
    params: query
  })
}

/** 查询面试官详情 */
export function getKnowsRole(roleId) {
  return request({
    url: '/knows/role/' + roleId,
    method: 'get'
  })
}

/** 新增面试官 */
export function addKnowsRole(data) {
  return request({
    url: '/knows/role',
    method: 'post',
    data: data
  })
}

/** 修改面试官 */
export function updateKnowsRole(data) {
  return request({
    url: '/knows/role',
    method: 'put',
    data: data
  })
}

/** 删除面试官 */
export function delKnowsRole(roleId) {
  return request({
    url: '/knows/role/' + roleId,
    method: 'delete'
  })
}

/** 启禁切换 */
export function changeKnowsRoleStatus(data) {
  return request({
    url: '/knows/role/changeStatus',
    method: 'put',
    data: data
  })
}
