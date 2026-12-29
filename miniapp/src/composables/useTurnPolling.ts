import { ref, shallowRef, onUnmounted } from 'vue'
import type { TurnEventEnvelope, TurnEventsResponse } from '../services/turn'
import { pollTurnEvents } from '../services/turn'
import { mapApiError, type KnowsErrorView } from '../utils/error-map'

export type TurnPhase =
  | 'idle'
  | 'submitting'
  | 'queued'
  | 'running'
  | 'streaming'
  | 'completed'
  | 'failed'
  | 'cancelled'
  | 'reconnecting'

export const TERMINAL_PHASES: ReadonlySet<TurnPhase> = new Set(['completed', 'failed', 'cancelled'])

export const POLL_INTERVAL_MS = 500
export const POLL_BACKOFF_SEQUENCE_MS = [500, 800, 1000, 1400, 2000] as const
export const POLL_MAX_INTERVAL_MS = 2000
export const POLL_FAILURE_BASE_MS = 500
export const POLL_FAILURE_MAX_MS = 5000

export interface TurnPollingCallbacks {
  onStateChange?: (state: TurnPollingSnapshot) => void
  onEvent?: (event: TurnEventEnvelope) => void
  onDelta?: (text: string, event: TurnEventEnvelope) => void
  onError?: (error: KnowsErrorView) => void
  onTerminal?: (state: TurnPollingSnapshot) => void
}

export interface TurnPollingOptions extends TurnPollingCallbacks {
  pollFn?: (turnId: number, opts: { afterSeq: number; limit?: number }) => Promise<TurnEventsResponse>
  scheduler?: {
    setTimeout: (fn: () => void, ms: number) => any
    clearTimeout: (id: any) => void
  }
  now?: () => number
  /** Default-off feature switch; main path is polling. */
  enableChunked?: boolean
  pollLimit?: number
}

export interface TurnPollingSnapshot {
  phase: TurnPhase
  turnId?: number
  lastSeq: number
  attempt: number
  failureCount: number
  nextDelayMs: number
  paused: boolean
  disposed: boolean
  reconnecting: boolean
  lastError?: KnowsErrorView
  terminalReason?: string
}

function clampNonNegativeInt(value: unknown, fallback: number): number {
  const n = Number(value)
  if (Number.isInteger(n) && n >= 0) return n
  return fallback
}

function toPositiveInt(value: unknown): number | undefined {
  const n = Number(value)
  if (Number.isInteger(n) && n > 0) return n
  return undefined
}

function isObject(v: unknown): v is Record<string, unknown> {
  return v !== null && typeof v === 'object' && !Array.isArray(v)
}

export function nextEmptyPollDelayMs(currentDelayMs: number): number {
  const current = Math.max(0, Number(currentDelayMs) || 0)
  if (current < POLL_INTERVAL_MS) return POLL_INTERVAL_MS
  for (const step of POLL_BACKOFF_SEQUENCE_MS) {
    if (step > current) return Math.min(step, POLL_MAX_INTERVAL_MS)
  }
  return POLL_MAX_INTERVAL_MS
}

export function nextFailureDelayMs(failureCount: number): number {
  const n = Math.max(1, Number(failureCount) || 1)
  const delay = POLL_FAILURE_BASE_MS * Math.pow(2, n - 1)
  return Math.min(POLL_FAILURE_MAX_MS, Math.max(POLL_INTERVAL_MS, delay))
}

export function normalizeTurnPhase(status: unknown): TurnPhase {
  const s = typeof status === 'string' ? status.trim().toLowerCase() : ''
  switch (s) {
    case 'idle': return 'idle'
    case 'submitting': return 'submitting'
    case 'queued': return 'queued'
    case 'running': return 'running'
    case 'streaming': return 'streaming'
    case 'done':
    case 'completed':
    case 'succeeded':
    case 'success': return 'completed'
    case 'failed':
    case 'error': return 'failed'
    case 'cancelled':
    case 'canceled': return 'cancelled'
    case 'reconnecting': return 'reconnecting'
    default: return 'running'
  }
}

export class TurnPollingController {
  private opts: Required<Pick<TurnPollingOptions, 'enableChunked' | 'pollLimit'>> & TurnPollingOptions
  private scheduler: { setTimeout: (fn: () => void, ms: number) => any; clearTimeout: (id: any) => void }
  private pollFn: (turnId: number, opts: { afterSeq: number; limit?: number }) => Promise<TurnEventsResponse>
  private timer: any = null
  private inFlight = false
  private pendingImmediate = false
  private state: TurnPollingSnapshot = {
    phase: 'idle', turnId: undefined, lastSeq: 0, attempt: 0, failureCount: 0,
    nextDelayMs: POLL_INTERVAL_MS, paused: false, disposed: false, reconnecting: false,
    lastError: undefined, terminalReason: undefined,
  }

  constructor(options: TurnPollingOptions = {}) {
    this.opts = { enableChunked: false, pollLimit: 50, ...options }
    this.scheduler = options.scheduler || { setTimeout: (fn, ms) => setTimeout(fn, ms), clearTimeout: (id) => clearTimeout(id) }
    this.pollFn = options.pollFn || ((turnId, opts) => pollTurnEvents(turnId, opts))
  }

  getSnapshot(): TurnPollingSnapshot { return { ...this.state } }
  getPhase(): TurnPhase { return this.state.phase }
  getLastSeq(): number { return this.state.lastSeq }
  isTerminal(): boolean { return TERMINAL_PHASES.has(this.state.phase) }

  markSubmitting(): void {
    if (this.state.disposed) return
    this.clearTimer()
    this.update({ phase: 'submitting', turnId: undefined, lastSeq: 0, attempt: 0, failureCount: 0, nextDelayMs: POLL_INTERVAL_MS, reconnecting: false, lastError: undefined, terminalReason: undefined })
  }

  /** Bind to a turn and start polling from afterSeq. Schedules immediate catch-up when not paused. */
  start(turnId: number, afterSeq = this.state.lastSeq, phase?: TurnPhase): void {
    if (this.state.disposed) return
    const tid = toPositiveInt(turnId)
    if (!tid) throw new Error('turnId is required')
    this.clearTimer()
    this.update({
      phase: phase || 'queued', turnId: tid, lastSeq: Math.max(0, clampNonNegativeInt(afterSeq, 0)),
      attempt: 0, failureCount: 0, nextDelayMs: POLL_INTERVAL_MS, reconnecting: false, lastError: undefined, terminalReason: undefined,
    })
    if (!this.state.paused) this.schedule(0)
  }

  /** Pause polling (onHide). Keeps lastSeq for resume. */
  pause(): void {
    if (this.state.disposed || this.state.paused) return
    this.state.paused = true
    this.clearTimer()
    this.emitChange()
  }

  /** Resume polling (onShow). Immediately catch up by lastSeq. */
  resume(): void {
    if (this.state.disposed || !this.state.paused) return
    this.state.paused = false
    this.emitChange()
    if (!this.isTerminal() && this.state.turnId) this.schedule(0)
  }

  /** Dispose permanently (unmount). Clears all timers. */
  dispose(): void {
    if (this.state.disposed) return
    this.state.disposed = true
    this.clearTimer()
    this.emitChange()
  }

  /** Manual visible retry after failure/conflict recovery. */
  retryNow(): void {
    if (this.state.disposed || !this.state.turnId || this.isTerminal()) return
    this.state.paused = false
    this.state.reconnecting = false
    this.state.failureCount = 0
    this.state.nextDelayMs = POLL_INTERVAL_MS
    this.clearTimer()
    this.emitChange()
    this.schedule(0)
  }

  private update(patch: Partial<TurnPollingSnapshot>): void { this.state = { ...this.state, ...patch }; this.emitChange() }
  private emitChange(): void { this.opts.onStateChange?.(this.getSnapshot()) }
  private clearTimer(): void { if (this.timer != null) { this.scheduler.clearTimeout(this.timer); this.timer = null } }

  private schedule(delayMs: number): void {
    if (this.state.disposed || this.state.paused || this.isTerminal() || !this.state.turnId) return
    this.clearTimer()
    const delay = Math.max(0, Number(delayMs) || 0)
    this.state.nextDelayMs = delay
    this.timer = this.scheduler.setTimeout(() => { this.timer = null; void this.tick() }, delay)
  }

  private async tick(): Promise<void> {
    if (this.state.disposed || this.state.paused || this.isTerminal() || !this.state.turnId) return
    if (this.inFlight) { this.pendingImmediate = true; return }
    this.inFlight = true
    const turnId = this.state.turnId
    const afterSeq = this.state.lastSeq
    try {
      const res = await this.pollFn(turnId, { afterSeq, limit: this.opts.pollLimit })
      if (this.state.disposed || this.state.paused || this.state.turnId !== turnId) return
      this.handlePollSuccess(res)
    } catch (err) {
      if (this.state.disposed || this.state.paused || this.state.turnId !== turnId) return
      this.handlePollFailure(err)
    } finally {
      this.inFlight = false
      if (this.pendingImmediate && !this.state.disposed && !this.state.paused && !this.isTerminal()) {
        this.pendingImmediate = false
        this.schedule(0)
      }
    }
  }

  private handlePollSuccess(res: TurnEventsResponse): void {
    const rawEvents = Array.isArray((res as any)?.events) ? (res as any).events as unknown[] : []
    let accepted = 0
    let terminal: TurnPhase | null = null
    let terminalReason: string | undefined

    for (const raw of rawEvents) {
      const event = this.normalizeEvent(raw)
      if (!event) continue
      if (event.seq <= this.state.lastSeq) continue // monotonic dedupe
      this.state.lastSeq = event.seq
      accepted += 1
      this.opts.onEvent?.(event)

      if (event.type === 'delta') {
        const text = this.extractDeltaText(event)
        if (text) this.opts.onDelta?.(text, event)
        if (!TERMINAL_PHASES.has(this.state.phase)) this.state.phase = 'streaming'
      } else if (event.type === 'turn.started') {
        if (!TERMINAL_PHASES.has(this.state.phase) && this.state.phase !== 'streaming') this.state.phase = 'queued'
      } else if (event.type === 'intent' || event.type === 'citation' || event.type === 'score' || event.type === 'usage') {
        if (!TERMINAL_PHASES.has(this.state.phase) && this.state.phase !== 'streaming') this.state.phase = 'running'
      } else if (event.type === 'error') {
        terminal = 'failed'
        terminalReason = typeof (event.payload as any)?.message === 'string' ? (event.payload as any).message : '回复生成失败'
        this.state.lastError = mapApiError({ code: (event.payload as any)?.code || 'AI_MID_STREAM_FAILED', message: (event.payload as any)?.message, traceId: (event.payload as any)?.traceId })
      } else if (event.type === 'done') {
        terminal = this.resolveDonePhase(event)
        terminalReason = typeof (event.payload as any)?.message === 'string' ? (event.payload as any).message : terminalReason
      }
      if (terminal) break
    }

    const nextAfterSeq = toPositiveInt((res as any)?.nextAfterSeq)
    if (nextAfterSeq && nextAfterSeq > this.state.lastSeq && (rawEvents.length === 0 || accepted > 0)) {
      this.state.lastSeq = nextAfterSeq
    }

    this.state.attempt += 1
    this.state.failureCount = 0
    this.state.reconnecting = false

    if (terminal) {
      this.state.phase = terminal
      this.state.terminalReason = terminalReason
      this.clearTimer()
      this.emitChange()
      this.opts.onTerminal?.(this.getSnapshot())
      return
    }

    // New event => reset to 500ms. Empty poll => 500->800->1000->1400->2000 capped.
    this.state.nextDelayMs = accepted > 0 ? POLL_INTERVAL_MS : nextEmptyPollDelayMs(this.state.nextDelayMs)
    if (this.state.phase === 'idle' || this.state.phase === 'submitting') this.state.phase = 'queued'
    this.emitChange()
    this.schedule(this.state.nextDelayMs)
  }

  private handlePollFailure(err: unknown): void {
    this.state.failureCount += 1
    this.state.reconnecting = true
    this.state.lastError = mapApiError(err)
    this.state.phase = 'reconnecting'
    this.state.nextDelayMs = nextFailureDelayMs(this.state.failureCount)
    this.emitChange()
    this.opts.onError?.(this.state.lastError)
    this.schedule(this.state.nextDelayMs)
  }

  private resolveDonePhase(event: TurnEventEnvelope): TurnPhase {
    const p = event.payload as any
    const status = typeof p?.status === 'string' ? p.status.toLowerCase() : ''
    if (status === 'cancelled' || status === 'canceled') return 'cancelled'
    if (status === 'failed' || status === 'error') {
      this.state.lastError = mapApiError({ code: p?.code || 'AI_MID_STREAM_FAILED', message: p?.message, traceId: p?.traceId })
      return 'failed'
    }
    return 'completed'
  }

  private extractDeltaText(event: TurnEventEnvelope): string {
    const p = event.payload as any
    if (!p) return ''
    if (typeof p.text === 'string') return p.text
    if (typeof p.delta === 'string') return p.delta
    if (typeof p.content === 'string') return p.content
    return ''
  }

  private normalizeEvent(raw: unknown): TurnEventEnvelope | null {
    if (!isObject(raw)) { console.warn('[turn-polling] ignore non-object event'); return null }
    const turnId = toPositiveInt(raw.turnId)
    const seq = Number(raw.seq)
    const type = typeof raw.type === 'string' ? raw.type : ''
    const payload = isObject(raw.payload) ? (raw.payload as Record<string, unknown>) : null
    if (!turnId || !Number.isInteger(seq) || seq < 0 || !type || !payload) {
      console.warn('[turn-polling] ignore invalid event', raw)
      return null
    }
    return { turnId, seq, schemaVersion: raw.schemaVersion === undefined ? undefined : Number(raw.schemaVersion), type, payload, timestampMs: raw.timestampMs === undefined ? undefined : Number(raw.timestampMs) }
  }
}

export function createTurnPollingController(options: TurnPollingOptions = {}): TurnPollingController {
  return new TurnPollingController(options)
}

/**
 * Vue composable wrapper for miniapp pages.
 * - auto disposes on unmount
 * - page should wire onHide/onShow (from @dcloudio/uni-app) to pause()/resume()
 */
export function useTurnPolling(options: TurnPollingOptions & {
  registerOnHide?: (fn: () => void) => void
  registerOnShow?: (fn: () => void) => void
} = {}) {
  const controller = shallowRef<TurnPollingController>(null as any)
  const snapshot = ref<TurnPollingSnapshot>({
    phase: 'idle', lastSeq: 0, attempt: 0, failureCount: 0, nextDelayMs: POLL_INTERVAL_MS,
    paused: false, disposed: false, reconnecting: false,
  })

  const hooked = createTurnPollingController({
    ...options,
    enableChunked: options.enableChunked ?? false,
    onStateChange: (s) => { snapshot.value = s; options.onStateChange?.(s) },
  })
  controller.value = hooked
  snapshot.value = hooked.getSnapshot()

  options.registerOnHide?.(() => controller.value.pause())
  options.registerOnShow?.(() => controller.value.resume())
  onUnmounted(() => controller.value.dispose())

  return {
    snapshot,
    get controller() { return controller.value },
    start: (turnId: number, afterSeq?: number, phase?: TurnPhase) => controller.value.start(turnId, afterSeq, phase),
    pause: () => controller.value.pause(),
    resume: () => controller.value.resume(),
    dispose: () => controller.value.dispose(),
    retryNow: () => controller.value.retryNow(),
    markSubmitting: () => controller.value.markSubmitting(),
  }
}


