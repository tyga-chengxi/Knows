import request from '@/utils/request'

/** 某职业下全部模板（1~5） */
export function listPromptByCareer(careerId) {
  return request({
    url: '/knows/prompt/career/' + careerId,
    method: 'get'
  })
}

/** 单条模板（职业×难度） */
export function getPrompt(careerId, difficulty) {
  return request({
    url: '/knows/prompt/' + careerId + '/' + difficulty,
    method: 'get'
  })
}

/** 新增模板 */
export function addPrompt(data) {
  return request({
    url: '/knows/prompt',
    method: 'post',
    data: data
  })
}

/** 修改模板 */
export function updatePrompt(data) {
  return request({
    url: '/knows/prompt',
    method: 'put',
    data: data
  })
}

/** 删除模板 */
export function delPrompt(templateId) {
  return request({
    url: '/knows/prompt/' + templateId,
    method: 'delete'
  })
}
