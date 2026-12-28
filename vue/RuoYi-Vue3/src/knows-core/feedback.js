import { ElMessage, ElMessageBox } from 'element-plus'

/**
 * Knows Teleport 消息/确认框薄封装。
 * C 端浮层默认挂 knows-layer；后台管理页传 knows-admin-layer（或第二参数 layer）。
 * 保留 Element 原调用语义（options/回调/Promise 返回值），仅强制合并 customClass。
 */
export const KNOWS_LAYER = 'knows-layer'
export const KNOWS_ADMIN_LAYER = 'knows-admin-layer'

function mergeCustomClass(customClass, layer) {
  const extra = typeof customClass === 'string' ? customClass.trim() : ''
  const hasExplicitLayer = /(^|\s)knows-(?:admin-)?layer(?=\s|$)/.test(extra)
  const base = hasExplicitLayer ? '' : (layer || KNOWS_LAYER)
  return [base, extra].filter(Boolean).join(' ') || KNOWS_LAYER
}

function withLayer(options, layer) {
  const source = typeof options === 'string' ? { message: options } : { ...(options || {}) }
  return { ...source, customClass: mergeCustomClass(source.customClass, layer) }
}

export function knowsMessage(options, layer = KNOWS_LAYER) {
  return ElMessage(withLayer(options, layer))
}

export function knowsMessageBox(options = {}, layer = KNOWS_LAYER) {
  return ElMessageBox(withLayer(options, layer))
}

export function knowsConfirm(message, title = '', options = {}, layer = KNOWS_LAYER) {
  return ElMessageBox.confirm(message, title, withLayer(options, layer))
}
