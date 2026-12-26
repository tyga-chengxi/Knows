import { ERROR_CODES, ERROR_CATALOG, getErrorMeta, getErrorMessage } from '@knows/contracts/errors'

const KNOWN_CODES = new Set(Object.keys(ERROR_CATALOG))

/** 统一业务/网络异常，携带契约稳定错误码、可重试标志与中文文案 */
export class KnowsApiError extends Error {
  constructor({ code, httpStatus, category, retryable, userMessage, serverMessage, traceId, data, cause }) {
    const resolved = KNOWN_CODES.has(code) ? code : ERROR_CODES.INTERNAL_ERROR
    const meta = getErrorMeta(resolved)
    const message = userMessage || meta.userMessage
    super(message)
    this.name = 'KnowsApiError'
    this.isKnowsError = true
    this.code = resolved
    this.httpStatus = Number.isFinite(httpStatus) ? httpStatus : meta.httpStatus
    this.category = category || meta.category
    this.retryable = typeof retryable === 'boolean' ? retryable : meta.retryable
    this.userMessage = message
    this.serverMessage = serverMessage || ''
    this.traceId = typeof traceId === 'string' ? traceId : ''
    this.data = data === undefined ? null : data
    if (cause !== undefined) this.cause = cause
  }
}

export function mapHttpStatusToErrorCode(httpStatus, serverMessage = '') {
  const s = Number(httpStatus)
  const msg = String(serverMessage || '')
  if (s === 400 || s === 422) return ERROR_CODES.VALIDATION_FAILED
  if (s === 401) return ERROR_CODES.AUTH_REQUIRED
  if (s === 403) return (msg.includes('配额') || msg.includes('上限')) ? ERROR_CODES.QUOTA_EXCEEDED : ERROR_CODES.PERM_DENIED
  if (s === 404) return ERROR_CODES.RESOURCE_NOT_FOUND
  if (s === 409) return ERROR_CODES.TURN_CONFLICT
  if (s === 429) return (msg.includes('预算') || msg.includes('额度')) ? ERROR_CODES.AI_BUDGET_EXCEEDED : ERROR_CODES.AI_CONCURRENCY_LIMITED
  if (s === 499) return ERROR_CODES.TURN_CANCELLED
  if (s === 502) return ERROR_CODES.AI_UPSTREAM_ERROR
  if (s === 503) return ERROR_CODES.AI_UPSTREAM_UNAVAILABLE
  if (s === 504) return ERROR_CODES.AI_UPSTREAM_TIMEOUT
  return ERROR_CODES.INTERNAL_ERROR
}

export function normalizeKnowsError(input, { httpStatus, fallbackCode } = {}) {
  if (input?.isKnowsError) return input
  if (input?.name === 'ContractViolationError') {
    return new KnowsApiError({
      code: ERROR_CODES.INTERNAL_ERROR,
      httpStatus: httpStatus || 500,
      retryable: false,
      userMessage: '服务响应格式异常，请稍后重试',
      serverMessage: input.message,
      cause: input,
    })
  }
  if (typeof input === 'string') {
    const code = KNOWN_CODES.has(input) ? input : (fallbackCode || ERROR_CODES.INTERNAL_ERROR)
    return new KnowsApiError({ code, httpStatus, userMessage: getErrorMessage(code, KNOWN_CODES.has(input) ? undefined : input), serverMessage: input })
  }

  const raw = input && typeof input === 'object' ? input : {}
  const src = (raw.response?.data && typeof raw.response.data === 'object') ? raw.response.data : raw
  const status = Number(httpStatus ?? raw.response?.status ?? raw.httpStatus ?? raw.status)
  const serverMessage = String(src.message || src.msg || raw.message || '')
  const rawCode = src.code

  let code = fallbackCode || ERROR_CODES.INTERNAL_ERROR
  if (typeof rawCode === 'string' && KNOWN_CODES.has(rawCode)) code = rawCode
  else if (typeof rawCode === 'number' && rawCode !== 200) code = mapHttpStatusToErrorCode(rawCode, serverMessage)
  else if (Number.isFinite(status) && status >= 400) code = mapHttpStatusToErrorCode(status, serverMessage)
  else if (raw.name === 'AbortError' || raw.code === 'ABORT_ERR') code = ERROR_CODES.TURN_CANCELLED
  else if (raw.name === 'TimeoutError' || raw.code === 'ECONNABORTED') code = ERROR_CODES.AI_UPSTREAM_TIMEOUT

  return new KnowsApiError({
    code,
    httpStatus: Number.isFinite(status) ? status : undefined,
    userMessage: getErrorMessage(code, serverMessage || undefined),
    serverMessage,
    traceId: typeof src.traceId === 'string' ? src.traceId : '',
    data: src.data,
    cause: input instanceof Error ? input : undefined,
  })
}

export function isRetryableError(error) { return normalizeKnowsError(error).retryable }
export function resolveUserMessage(error, fallback) { return error ? normalizeKnowsError(error).userMessage : (fallback || ERROR_CATALOG.INTERNAL_ERROR.userMessage) }
export { ERROR_CODES, ERROR_CATALOG, getErrorMeta, getErrorMessage }
