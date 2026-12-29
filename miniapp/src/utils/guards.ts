import {
  validateErrorEnvelope,
  validateTurnSubmitResult,
  validateTurnEventEnvelope,
  validateTurnEventsResponse,
  validateAuthTokenResponse,
  validateAiUsageSummary,
  ContractViolationError
} from '../contracts'

export type GuardResult<T> =
  | { ok: true; data: T }
  | { ok: false; error: ContractViolationError }

function safe<T>(fn: () => T): GuardResult<T> {
  try {
    return { ok: true, data: fn() }
  } catch (e) {
    if (e instanceof ContractViolationError) return { ok: false, error: e }
    return {
      ok: false,
      error: new ContractViolationError('Unknown', e instanceof Error ? e.message : 'invalid payload', e)
    }
  }
}

export function guardErrorEnvelope(value: unknown) {
  return safe(() => validateErrorEnvelope(value))
}

export function guardTurnSubmitResult(value: unknown) {
  return safe(() => validateTurnSubmitResult(value))
}

export function guardTurnEventEnvelope(value: unknown) {
  return safe(() => validateTurnEventEnvelope(value))
}

export function guardTurnEventsResponse(value: unknown) {
  return safe(() => validateTurnEventsResponse(value))
}

export function guardAuthTokenResponse(value: unknown) {
  return safe(() => validateAuthTokenResponse(value))
}

export function guardAiUsageSummary(value: unknown) {
  return safe(() => validateAiUsageSummary(value))
}

export function isContractViolation(error: unknown): error is ContractViolationError {
  return error instanceof ContractViolationError
}

export { ContractViolationError }
