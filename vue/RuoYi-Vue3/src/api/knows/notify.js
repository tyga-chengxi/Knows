import request from '@/utils/request'

/** 我的通知设置（含实际收件邮箱与邮件通道状态） */
export function getNotifySetting() {
  return request({
    url: '/knows/notify/setting',
    method: 'get'
  })
}

/** 保存通知设置（开启时后端校验收件邮箱是否可用） */
export function saveNotifySetting(data) {
  return request({
    url: '/knows/notify/setting',
    method: 'put',
    data: data
  })
}

/** 立即试发一封测试邮件 */
export function sendTestMail() {
  return request({
    url: '/knows/notify/test',
    method: 'post'
  })
}

/** 我的发送记录（提醒 + 周报） */
export function listNotifyLogs(limit = 20) {
  return request({
    url: '/knows/notify/logs',
    method: 'get',
    params: { limit }
  })
}

/** 我的长期记忆（薄弱点/技能画像） */
export function listMemories(limit = 50) {
  return request({
    url: '/knows/notify/memories',
    method: 'get',
    params: { limit }
  })
}
