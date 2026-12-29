import { describe, it, expect } from 'vitest'
import { resolveErrorMessage, mapApiError, isKnownErrorCode, FALLBACK_MESSAGE } from '../src/utils/error-map'
import { ERROR_CODES } from '../src/contracts'

describe('error-map', () => {
  it('resolves known error code to Chinese message from contract', () => {
    expect(resolveErrorMessage(ERROR_CODES.AUTH_REQUIRED)).toBe('登录状态已失效，请重新登录')
    expect(resolveErrorMessage('QUOTA_EXCEEDED')).toContain('配额')
  })

  it('falls back for unknown code', () => {
    expect(resolveErrorMessage('SOMETHING_NEW')).toBe(FALLBACK_MESSAGE)
    expect(resolveErrorMessage(undefined, '自定义兜底')).toBe('自定义兜底')
  })

  it('maps known api error envelope and preserves traceId/retryable', () => {
    const view = mapApiError({ code: 'AI_UPSTREAM_TIMEOUT', message: 'timeout', traceId: 't-123' })
    expect(view.code).toBe('AI_UPSTREAM_TIMEOUT')
    expect(view.message).toContain('超时')
    expect(view.traceId).toBe('t-123')
    expect(view.retryable).toBe(true)
    expect(view.httpStatus).toBe(504)
  })

  it('maps unknown error with backend message and fallback', () => {
    const view = mapApiError({ code: 'WEIRD', message: '后端自定义', traceId: 't-9' })
    expect(view.code).toBe('WEIRD')
    expect(view.message).toBe('后端自定义')
    expect(view.traceId).toBe('t-9')
    expect(view.retryable).toBe(false)
  })

  it('maps non-object/empty input to safe fallback', () => {
    const view = mapApiError(null)
    expect(view.code).toBe('UNKNOWN_ERROR')
    expect(view.message).toBe(FALLBACK_MESSAGE)
    expect(view.retryable).toBe(false)
  })

  it('detects known error codes', () => {
    expect(isKnownErrorCode('INTERNAL_ERROR')).toBe(true)
    expect(isKnownErrorCode('NOT_A_CODE')).toBe(false)
    expect(isKnownErrorCode(123)).toBe(false)
  })
})
