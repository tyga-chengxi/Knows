/**
 * Turn service (M4 S2).
 * - Submit turn with Idempotency-Key; handle 409 conflict by surfacing in-progress turnId.
 * - Poll turn events incrementally (mode=poll&afterSeq=).
 * - Cancel in-progress turn.
 * - Uses contracts path constants + validators; dirty events are guarded by callers.
 */
import { http } from './http'
import type { HttpErrorShape } from './http'
import {
  API_ENDPOINTS,
  buildApiPath,
  validateTurnSubmitResult,
  validateTurnEventsResponse,
  ERROR_CODES,
} from '../contracts'

export type TurnStatus = 'queued' | 'running' | 'streaming' | 'done' | 'failed' | 'cancelled' | string

export interface TurnSubmitResult {
  turnId: number
  status: TurnStatus
  sessionId?: number
  streamPath?: string
  pollPath?: string
  acceptedAtMs?: number
  idempotencyKey?: string
  [key: string]: unknown
}

export interface TurnEventEnvelope {
  turnId: number
  seq: number
  schemaVersion?: number
  type: string
  payload: Record<string, unknown>
  timestampMs?: number
}

export interface TurnEventsResponse {
  events: TurnEventEnvelope[]
  nextAfterSeq?: number
  hasMore?: boolean
  [key: string]: unknown
}

export class TurnConflictError extends Error {
  code: string
  turnId?: number
  traceId: string
  httpStatus?: number
  raw?: unknown

  constructor(message: string, opts: { turnId?: number; traceId?: string; httpStatus?: number; raw?: unknown }) {
    super(message)
    this.name = 'TurnConflictError'
    this.code = ERROR_CODES.TURN_CONFLICT
    this.turnId = opts.turnId
    this.traceId = opts.traceId || ''
    this.httpStatus = opts.httpStatus
    this.raw = opts.raw
  }
}

export function createIdempotencyKey(prefix = 'turn'): string {
  const ts = Date.now().toString(36)
  const rand = Math.random().toString(36).slice(2, 10)
  return `${prefix}-${ts}-${rand}`
}

function toPositiveInt(value: unknown): number | undefined {
  const n = Number(value)
  if (Number.isInteger(n) && n > 0) return n
  return undefined
}

function extractConflictTurnId(err: unknown): number | undefined {
  const e = err as any
  if (!e || typeof e !== 'object') return undefined
  // Common shapes: {data:{turnId}}, {data:{data:{turnId}}}, {turnId}
  const candidates = [e.data?.turnId, e.data?.data?.turnId, e.turnId, e.data?.activeTurnId, e.data?.currentTurnId]
  for (const c of candidates) {
    const n = toPositiveInt(c)
    if (n) return n
  }
  return undefined
}

function isConflictError(err: unknown): boolean {
  const e = err as HttpErrorShape | any
  const code = e?.code
  const status = e?.httpStatus
  return code === ERROR_CODES.TURN_CONFLICT || code === 'TURN_CONFLICT' || status === 409 || code === '409'
}

/** Submit a new turn for a session. */
export async function submitTurn(
  sessionId: number | string,
  content: string,
  options: { idempotencyKey?: string; retryOfTurnId?: number } = {}
): Promise<TurnSubmitResult> {
  const idempotencyKey = options.idempotencyKey || createIdempotencyKey('turn')
  const url = buildApiPath(API_ENDPOINTS.submitChatTurn.path, { sessionId })
  const body: Record<string, unknown> = { content, idempotencyKey }
  if (options.retryOfTurnId !== undefined && options.retryOfTurnId !== null) {
    body.retryOfTurnId = options.retryOfTurnId
  }
  try {
    const res = await http.post<unknown>(url, body, { 'Idempotency-Key': idempotencyKey })
    const validated = validateTurnSubmitResult(res) as TurnSubmitResult
    return { ...validated, idempotencyKey }
  } catch (err) {
    if (isConflictError(err)) {
      const e = err as HttpErrorShape
      const turnId = extractConflictTurnId(err)
      throw new TurnConflictError(
        typeof e?.message === 'string' && e.message ? e.message : '当前会话已有正在生成的回复',
        { turnId, traceId: e?.traceId, httpStatus: e?.httpStatus ?? 409, raw: err }
      )
    }
    throw err
  }
}

/** Poll turn events incrementally. */
export async function pollTurnEvents(
  turnId: number | string,
  options: { afterSeq?: number; limit?: number } = {}
): Promise<TurnEventsResponse> {
  const afterSeq = Math.max(0, Number(options.afterSeq) || 0)
  const limit = Math.max(1, Number(options.limit) || 50)
  const base = buildApiPath(API_ENDPOINTS.streamOrPollTurnEvents.path, { turnId })
  const sep = base.includes('?') ? '&' : '?'
  const url = `${base}${sep}mode=poll&afterSeq=${encodeURIComponent(String(afterSeq))}&limit=${encodeURIComponent(String(limit))}`
  const res = await http.get<unknown>(url)
  return validateTurnEventsResponse(res) as TurnEventsResponse
}

/** Cancel an in-progress turn. */
export async function cancelTurn(turnId: number | string): Promise<unknown> {
  const url = buildApiPath(API_ENDPOINTS.cancelChatTurn.path, { turnId })
  return http.post<unknown>(url, {})
}

/** Fetch turn snapshot (optional recovery aid). */
export async function getTurnSnapshot(turnId: number | string): Promise<TurnEventsResponse> {
  const url = buildApiPath(API_ENDPOINTS.getChatTurnSnapshot.path, { turnId })
  const res = await http.get<unknown>(url)
  return validateTurnEventsResponse(res) as TurnEventsResponse
}
