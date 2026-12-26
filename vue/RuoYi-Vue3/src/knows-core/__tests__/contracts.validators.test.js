import { describe, it, expect } from 'vitest'
import {
  ERROR_CODES,
  ERROR_CATALOG,
  getErrorMessage,
  ALL_TURN_EVENT_NAMES,
  TERMINAL_TURN_EVENT_NAMES,
  isTerminalTurnEvent,
  API_ENDPOINTS,
  buildApiPath,
  ContractViolationError,
  validateErrorEnvelope,
  validateTurnSubmitResult,
  validateTurnEventEnvelope,
  validateTurnEventsResponse,
  validateAuthTokenResponse,
  validateAiUsageSummary,
} from '@knows/contracts'

describe('M3 @knows/contracts 目录与运行时 shape guard', () => {
  it('错误码目录全覆盖且每项具备非空中文提示与合法 HTTP 状态', () => {
    const codes = Object.keys(ERROR_CODES)
    expect(codes.length).toBeGreaterThanOrEqual(20)
    for (const code of codes) {
      const meta = ERROR_CATALOG[code]
      expect(meta).toBeDefined()
      expect(meta.code).toBe(code)
      expect(meta.httpStatus).toBeGreaterThanOrEqual(200)
      expect(meta.httpStatus).toBeLessThanOrEqual(599)
      expect(typeof meta.userMessage).toBe('string')
      expect(meta.userMessage.trim().length).toBeGreaterThan(0)
      expect(getErrorMessage(code)).toBe(meta.userMessage)
    }
    expect(getErrorMessage('NON_EXISTENT_CODE', '自定义兜底')).toBe('自定义兜底')
  })

  it('事件常量与路径模板构建正确', () => {
    expect(ALL_TURN_EVENT_NAMES).toContain('turn.started')
    expect(ALL_TURN_EVENT_NAMES).toContain('heartbeat')
    expect(ALL_TURN_EVENT_NAMES).toContain('done')
    expect(TERMINAL_TURN_EVENT_NAMES).toEqual(['error', 'done'])
    expect(isTerminalTurnEvent('done')).toBe(true)
    expect(isTerminalTurnEvent('delta')).toBe(false)

    expect(buildApiPath(API_ENDPOINTS.submitChatTurn.path, { sessionId: 's-1' }))
      .toBe('/knows/sessions/s-1/turns')
    expect(() => buildApiPath(API_ENDPOINTS.submitChatTurn.path, {})).toThrow(/Missing path parameter/)
  })

  it('关键响应 shape guard 放行合法结构并拒绝畸形载荷', () => {
    const errEnv = validateErrorEnvelope({ code: 'TURN_CONFLICT', message: '冲突', traceId: 't-1' })
    expect(errEnv).toEqual({ code: 'TURN_CONFLICT', message: '冲突', data: null, traceId: 't-1' })
    expect(() => validateErrorEnvelope({ message: 'missing code' })).toThrow(ContractViolationError)

    expect(validateTurnSubmitResult({ turnId: 12, status: 'QUEUED' }).turnId).toBe(12)
    expect(() => validateTurnSubmitResult({ turnId: 0, status: 'QUEUED' })).toThrow(ContractViolationError)

    const ev = validateTurnEventEnvelope({
      turnId: 12,
      seq: 3,
      schemaVersion: 1,
      type: 'delta',
      payload: { content: '你好' },
      timestampMs: 1700000000000,
    })
    expect(ev.type).toBe('delta')
    expect(() => validateTurnEventEnvelope({ turnId: 12, seq: 1, type: 'ghost_event', payload: {} }))
      .toThrow(ContractViolationError)

    expect(validateTurnEventsResponse({ events: [ev] }).events).toHaveLength(1)
    expect(() => validateTurnEventsResponse({ events: 'not-array' })).toThrow(ContractViolationError)

    expect(validateAuthTokenResponse({ accessToken: 'jwt-abc' }).accessToken).toBe('jwt-abc')
    expect(() => validateAuthTokenResponse({})).toThrow(ContractViolationError)

    expect(validateAiUsageSummary({ totals: { calls: 1 }, breakdown: [] }).breakdown).toEqual([])
    expect(() => validateAiUsageSummary({ totals: null, breakdown: [] })).toThrow(ContractViolationError)
  })
})
