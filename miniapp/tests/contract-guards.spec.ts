import { describe, it, expect } from 'vitest'
import {
  guardErrorEnvelope,
  guardTurnSubmitResult,
  guardTurnEventEnvelope,
  guardTurnEventsResponse,
  guardAuthTokenResponse,
  guardAiUsageSummary,
  isContractViolation
} from '../src/utils/guards'
import { ContractViolationError } from '../src/contracts'

describe('contract guards', () => {
  it('accepts valid error envelope', () => {
    const r = guardErrorEnvelope({ code: 'AUTH_REQUIRED', message: 'x', traceId: 't1' })
    expect(r.ok).toBe(true)
    if (r.ok) {
      expect(r.data.code).toBe('AUTH_REQUIRED')
      expect(r.data.traceId).toBe('t1')
    }
  })

  it('rejects invalid error envelope', () => {
    const r = guardErrorEnvelope({ message: 'missing code' })
    expect(r.ok).toBe(false)
    if (!r.ok) {
      expect(isContractViolation(r.error)).toBe(true)
      expect(r.error).toBeInstanceOf(ContractViolationError)
      expect(r.error.contractName).toBe('ApiErrorResponse')
    }
  })

  it('accepts valid turn submit result', () => {
    const r = guardTurnSubmitResult({ turnId: 123, status: 'RUNNING' })
    expect(r.ok).toBe(true)
  })

  it('rejects invalid turn submit result', () => {
    expect(guardTurnSubmitResult({ turnId: 0, status: 'RUNNING' }).ok).toBe(false)
    expect(guardTurnSubmitResult({ turnId: 1 }).ok).toBe(false)
  })

  it('accepts valid turn event envelope', () => {
    const r = guardTurnEventEnvelope({
      turnId: 1,
      seq: 0,
      type: 'delta',
      payload: { text: 'hi' },
      timestampMs: 1700000000000
    })
    expect(r.ok).toBe(true)
  })

  it('rejects invalid turn event envelope', () => {
    expect(guardTurnEventEnvelope({ turnId: 1, seq: 0, type: 'unknown', payload: {} }).ok).toBe(false)
    expect(guardTurnEventEnvelope({ turnId: 1, seq: -1, type: 'delta', payload: {} }).ok).toBe(false)
    expect(guardTurnEventEnvelope(null).ok).toBe(false)
  })

  it('accepts valid turn events response and validates nested events', () => {
    const r = guardTurnEventsResponse({
      events: [
        { turnId: 1, seq: 1, type: 'turn.started', payload: {} },
        { turnId: 1, seq: 2, type: 'done', payload: { status: 'COMPLETED' } }
      ],
      nextAfterSeq: 2
    })
    expect(r.ok).toBe(true)
    if (r.ok) expect(r.data.events).toHaveLength(2)
  })

  it('rejects turn events response with bad nested event', () => {
    const r = guardTurnEventsResponse({ events: [{ turnId: 1, seq: 0, type: 'nope', payload: {} }] })
    expect(r.ok).toBe(false)
  })

  it('validates auth token and usage summary', () => {
    expect(guardAuthTokenResponse({ accessToken: 'a.b.c' }).ok).toBe(true)
    expect(guardAuthTokenResponse({}).ok).toBe(false)

    expect(guardAiUsageSummary({ totals: { tokens: 1 }, breakdown: [] }).ok).toBe(true)
    expect(guardAiUsageSummary({ totals: {} }).ok).toBe(false)
  })
})
