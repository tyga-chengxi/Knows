import { getErrorMessage, getErrorMeta, ERROR_CATALOG, ERROR_CODES } from '../contracts'

export type KnowsErrorView = {
  code: string
  message: string
  traceId: string
  retryable: boolean
  httpStatus?: number
}

const FALLBACK_MESSAGE = '请求失败，请稍后重试'

export function resolveErrorMessage(code?: unknown, fallback?: string): string {
  if (typeof code === 'string' && code.trim()) {
    const msg = getErrorMessage(code, fallback || FALLBACK_MESSAGE)
    return msg || fallback || FALLBACK_MESSAGE
  }
  return fallback || FALLBACK_MESSAGE
}

export function mapApiError(input: unknown, fallback = FALLBACK_MESSAGE): KnowsErrorView {
  const raw = (input && typeof input === 'object') ? (input as Record<string, unknown>) : {}
  const code = typeof raw.code === 'string' && raw.code.trim() ? raw.code.trim() : ''
  const traceId = typeof raw.traceId === 'string' ? raw.traceId : ''
  const backendMessage = typeof raw.message === 'string' ? raw.message.trim() : ''
  const meta = code ? getErrorMeta(code) : undefined
  const known = !!(code && Object.prototype.hasOwnProperty.call(ERROR_CATALOG, code))
  return {
    code: code || 'UNKNOWN_ERROR',
    message: known ? resolveErrorMessage(code, fallback) : (backendMessage || fallback),
    traceId,
    retryable: !!(known && meta && meta.retryable),
    httpStatus: known && meta ? meta.httpStatus : undefined
  }
}

export function isKnownErrorCode(code: unknown): code is string {
  return typeof code === 'string' && Object.prototype.hasOwnProperty.call(ERROR_CODES, code)
}

export { FALLBACK_MESSAGE }
