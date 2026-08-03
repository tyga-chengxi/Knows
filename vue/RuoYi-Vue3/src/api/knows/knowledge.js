import request from '@/utils/request'

/** 分页查询知识库列表 */
export function listKnowledge(query) {
  return request({
    url: '/knows/knowledge/list',
    method: 'get',
    params: query
  })
}

/** 查询知识库详情 */
export function getKnowledge(id) {
  return request({
    url: '/knows/knowledge/' + id,
    method: 'get'
  })
}

/** 新增知识条目 */
export function addKnowledge(data) {
  return request({
    url: '/knows/knowledge',
    method: 'post',
    data: data
  })
}

/** 修改知识条目 */
export function updateKnowledge(data) {
  return request({
    url: '/knows/knowledge',
    method: 'put',
    data: data
  })
}

/** 删除知识条目 */
export function delKnowledge(id) {
  return request({
    url: '/knows/knowledge/' + id,
    method: 'delete'
  })
}

/** 启禁切换 */
export function changeKnowledgeStatus(data) {
  return request({
    url: '/knows/knowledge/changeStatus',
    method: 'put',
    data: data
  })
}

/** 上传文档 */
export function uploadKnowledge(formData) {
  return request({
    url: '/knows/knowledge/upload',
    method: 'post',
    headers: { 'Content-Type': 'multipart/form-data' },
    data: formData
  })
}
