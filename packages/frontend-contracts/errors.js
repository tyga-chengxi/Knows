// AUTO-GENERATED from contracts/errors.yaml by scripts/generate-contracts.mjs. DO NOT EDIT.
export const ERROR_CATALOG_VERSION = 1

export const ERROR_CODES = Object.freeze({
  VALIDATION_FAILED: 'VALIDATION_FAILED',
  AUTH_REQUIRED: 'AUTH_REQUIRED',
  AUTH_TOKEN_EXPIRED: 'AUTH_TOKEN_EXPIRED',
  AUTH_SESSION_REVOKED: 'AUTH_SESSION_REVOKED',
  AUTH_REFRESH_REPLAY: 'AUTH_REFRESH_REPLAY',
  AUTH_AUDIENCE_MISMATCH: 'AUTH_AUDIENCE_MISMATCH',
  AUTH_SMS_RATE_LIMITED: 'AUTH_SMS_RATE_LIMITED',
  AUTH_SMS_CODE_INVALID: 'AUTH_SMS_CODE_INVALID',
  AUTH_PHONE_CONFLICT: 'AUTH_PHONE_CONFLICT',
  AUTH_EXTERNAL_BOUND: 'AUTH_EXTERNAL_BOUND',
  PERM_DENIED: 'PERM_DENIED',
  RESOURCE_NOT_FOUND: 'RESOURCE_NOT_FOUND',
  RATE_LIMITED: 'RATE_LIMITED',
  QUOTA_EXCEEDED: 'QUOTA_EXCEEDED',
  TURN_CONFLICT: 'TURN_CONFLICT',
  TURN_CANCELLED: 'TURN_CANCELLED',
  AI_BUDGET_EXCEEDED: 'AI_BUDGET_EXCEEDED',
  AI_CONCURRENCY_LIMITED: 'AI_CONCURRENCY_LIMITED',
  AI_UPSTREAM_TIMEOUT: 'AI_UPSTREAM_TIMEOUT',
  AI_UPSTREAM_UNAVAILABLE: 'AI_UPSTREAM_UNAVAILABLE',
  AI_UPSTREAM_ERROR: 'AI_UPSTREAM_ERROR',
  AI_MID_STREAM_FAILED: 'AI_MID_STREAM_FAILED',
  RAG_DEGRADED: 'RAG_DEGRADED',
  INTERNAL_ERROR: 'INTERNAL_ERROR',
})

export const ERROR_CATALOG = Object.freeze({
  VALIDATION_FAILED: Object.freeze({ code: 'VALIDATION_FAILED', httpStatus: 400, category: 'client', retryable: false, alert: false, userMessage: "请求参数不合法，请检查输入后重试" }),
  AUTH_REQUIRED: Object.freeze({ code: 'AUTH_REQUIRED', httpStatus: 401, category: 'auth', retryable: false, alert: false, userMessage: "登录状态已失效，请重新登录" }),
  AUTH_TOKEN_EXPIRED: Object.freeze({ code: 'AUTH_TOKEN_EXPIRED', httpStatus: 401, category: 'auth', retryable: true, alert: false, userMessage: "登录凭证已过期，正在尝试刷新会话" }),
  AUTH_SESSION_REVOKED: Object.freeze({ code: 'AUTH_SESSION_REVOKED', httpStatus: 401, category: 'auth', retryable: false, alert: false, userMessage: "当前设备登录态已被撤销，请重新登录" }),
  AUTH_REFRESH_REPLAY: Object.freeze({ code: 'AUTH_REFRESH_REPLAY', httpStatus: 401, category: 'auth', retryable: false, alert: true, userMessage: "检测到会话异常续期，已安全下线，请重新登录" }),
  AUTH_AUDIENCE_MISMATCH: Object.freeze({ code: 'AUTH_AUDIENCE_MISMATCH', httpStatus: 403, category: 'auth', retryable: false, alert: true, userMessage: "当前端凭证无权访问该接口" }),
  AUTH_SMS_RATE_LIMITED: Object.freeze({ code: 'AUTH_SMS_RATE_LIMITED', httpStatus: 429, category: 'auth', retryable: true, alert: false, userMessage: "验证码发送过于频繁，请稍后再试" }),
  AUTH_SMS_CODE_INVALID: Object.freeze({ code: 'AUTH_SMS_CODE_INVALID', httpStatus: 400, category: 'auth', retryable: false, alert: false, userMessage: "短信验证码错误或已过期，请重新获取" }),
  AUTH_PHONE_CONFLICT: Object.freeze({ code: 'AUTH_PHONE_CONFLICT', httpStatus: 409, category: 'auth', retryable: false, alert: false, userMessage: "该手机号已被其他账号绑定" }),
  AUTH_EXTERNAL_BOUND: Object.freeze({ code: 'AUTH_EXTERNAL_BOUND', httpStatus: 409, category: 'auth', retryable: false, alert: false, userMessage: "该外部身份已绑定其他账号，请先解绑" }),
  PERM_DENIED: Object.freeze({ code: 'PERM_DENIED', httpStatus: 403, category: 'permission', retryable: false, alert: false, userMessage: "没有权限执行该操作，请联系管理员授权" }),
  RESOURCE_NOT_FOUND: Object.freeze({ code: 'RESOURCE_NOT_FOUND', httpStatus: 404, category: 'client', retryable: false, alert: false, userMessage: "请求的资源不存在或已删除" }),
  RATE_LIMITED: Object.freeze({ code: 'RATE_LIMITED', httpStatus: 429, category: 'client', retryable: true, alert: false, userMessage: "请求过于频繁，请稍后再试" }),
  QUOTA_EXCEEDED: Object.freeze({ code: 'QUOTA_EXCEEDED', httpStatus: 403, category: 'quota', retryable: false, alert: false, userMessage: "当前角色使用配额已达上限，请明日或下月再试" }),
  TURN_CONFLICT: Object.freeze({ code: 'TURN_CONFLICT', httpStatus: 409, category: 'turn', retryable: true, alert: false, userMessage: "当前会话已有正在生成的回复，请等待完成或先停止生成" }),
  TURN_CANCELLED: Object.freeze({ code: 'TURN_CANCELLED', httpStatus: 499, category: 'turn', retryable: false, alert: false, userMessage: "已停止本轮回答生成" }),
  AI_BUDGET_EXCEEDED: Object.freeze({ code: 'AI_BUDGET_EXCEEDED', httpStatus: 429, category: 'ai', retryable: true, alert: true, userMessage: "平台 AI 服务额度暂已达上限，请稍后再试" }),
  AI_CONCURRENCY_LIMITED: Object.freeze({ code: 'AI_CONCURRENCY_LIMITED', httpStatus: 429, category: 'ai', retryable: true, alert: false, userMessage: "当前 AI 请求较多，请稍后重试" }),
  AI_UPSTREAM_TIMEOUT: Object.freeze({ code: 'AI_UPSTREAM_TIMEOUT', httpStatus: 504, category: 'ai', retryable: true, alert: true, userMessage: "AI 响应超时，请点击重试" }),
  AI_UPSTREAM_UNAVAILABLE: Object.freeze({ code: 'AI_UPSTREAM_UNAVAILABLE', httpStatus: 503, category: 'ai', retryable: true, alert: true, userMessage: "AI 服务暂时不可用，请稍后重试" }),
  AI_UPSTREAM_ERROR: Object.freeze({ code: 'AI_UPSTREAM_ERROR', httpStatus: 502, category: 'ai', retryable: true, alert: true, userMessage: "AI 服务开小差了，请点击重试" }),
  AI_MID_STREAM_FAILED: Object.freeze({ code: 'AI_MID_STREAM_FAILED', httpStatus: 502, category: 'ai', retryable: true, alert: true, userMessage: "回复生成中途中断，请点击重试本轮" }),
  RAG_DEGRADED: Object.freeze({ code: 'RAG_DEGRADED', httpStatus: 200, category: 'rag', retryable: false, alert: true, userMessage: "知识库检索已自动降级为关键词模式" }),
  INTERNAL_ERROR: Object.freeze({ code: 'INTERNAL_ERROR', httpStatus: 500, category: 'system', retryable: true, alert: true, userMessage: "系统繁忙，请稍后重试" }),
})

export function getErrorMeta(code) {
  if (typeof code === 'string' && Object.prototype.hasOwnProperty.call(ERROR_CATALOG, code)) {
    return ERROR_CATALOG[code]
  }
  return ERROR_CATALOG.INTERNAL_ERROR
}

export function getErrorMessage(code, fallbackMessage) {
  if (typeof code === 'string' && Object.prototype.hasOwnProperty.call(ERROR_CATALOG, code)) {
    return ERROR_CATALOG[code].userMessage
  }
  return fallbackMessage || ERROR_CATALOG.INTERNAL_ERROR.userMessage
}
