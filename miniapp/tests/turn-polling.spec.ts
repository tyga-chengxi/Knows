import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import {
  createTurnPollingController,
  POLL_INTERVAL_MS,
  POLL_BACKOFF_SEQUENCE_MS,
  nextEmptyPollDelayMs,
  nextFailureDelayMs,
} from '../src/composables/useTurnPolling'

type TimerEntry = { id: number; fn: () => void; ms: number; active: boolean }

function createFakeScheduler() {
  let now = 0
  let nextId = 1
  const timers: TimerEntry[] = []
  return {
    now: () => now,
    setTimeout(fn: () => void, ms: number) {
      const entry: TimerEntry = { id: nextId++, fn, ms, active: true }
      timers.push(entry)
      return entry.id
    },
    clearTimeout(id: any) {
      const t = timers.find(x => x.id === id)
      if (t) t.active = false
    },
    async tick(ms: number) {
      now += ms
      // run timers that are due (by creation order); support chained scheduling
      for (;;) {
        const idx = timers.findIndex(t => t.active && t.ms <= 0)
        if (idx === -1) break
        const t = timers[idx]
        t.active = false
        timers.splice(idx, 1)
        await t.fn()
      }
    },
    async advance(ms: number) {
      // advance in one shot by reducing remaining delays
      const target = now + ms
      // Step through scheduled timers in chronological order
      let guard = 0
      while (guard++ < 200) {
        const active = timers.filter(t => t.active).sort((a, b) => a.ms - b.ms)
        if (active.length === 0) { now = target; break }
        const next = active[0]
        const remaining = next.ms
        if (now + remaining > target) {
          // no timer due before target
          const delta = target - now
          for (const t of timers) if (t.active) t.ms -= delta
          now = target
          break
        }
        // advance to next timer
        const delta = remaining
        for (const t of timers) if (t.active) t.ms -= delta
        now += delta
        next.active = false
        timers.splice(timers.indexOf(next), 1)
        await next.fn()
        // continue loop to see newly scheduled timers
      }
    },
    pendingCount() { return timers.filter(t => t.active).length },
    pendingDelays() { return timers.filter(t => t.active).map(t => t.ms) },
  }
}

function flushMicrotasks() {
  return Promise.resolve().then(() => Promise.resolve())
}

describe('turn-polling backoff', () => {
  it('backs off empty polls 500->800->1000->1400->2000ms and caps at 2000', async () => {
    const sched = createFakeScheduler()
    const delays: number[] = []
    let call = 0
    const pollFn = vi.fn(async () => ({ events: [] }))
    const c = createTurnPollingController({
      pollFn,
      scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any },
      onStateChange: (s) => { if (s.nextDelayMs) delays.push(s.nextDelayMs) },
    })

    c.start(101, 0)
    // immediate tick scheduled at 0
    expect(pollFn).toHaveBeenCalledTimes(0)
    await sched.advance(0)
    await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(1)
    expect(c.getSnapshot().nextDelayMs).toBe(500)

    await sched.advance(500); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(2)
    expect(c.getSnapshot().nextDelayMs).toBe(800)

    await sched.advance(800); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(3)
    expect(c.getSnapshot().nextDelayMs).toBe(1000)

    await sched.advance(1000); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(4)
    expect(c.getSnapshot().nextDelayMs).toBe(1400)

    await sched.advance(1400); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(5)
    expect(c.getSnapshot().nextDelayMs).toBe(2000)

    // capped
    await sched.advance(2000); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(6)
    expect(c.getSnapshot().nextDelayMs).toBe(2000)

    c.dispose()
    expect(sched.pendingCount()).toBe(0)
  })

  it('resets delay to 500ms when a new event arrives', async () => {
    const sched = createFakeScheduler()
    let step = 0
    const pollFn = vi.fn(async () => {
      step += 1
      if (step === 1) return { events: [] } // empty -> 800
      if (step === 2) return { events: [] } // empty -> 1000
      if (step === 3) return { events: [{ turnId: 1, seq: 1, type: 'delta', payload: { text: 'hi' } }] }
      return { events: [] }
    })
    const c = createTurnPollingController({
      pollFn,
      scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any },
    })

    c.start(1, 0)
    await sched.advance(0); await flushMicrotasks() // poll 1, empty
    expect(c.getSnapshot().nextDelayMs).toBe(500)
    await sched.advance(500); await flushMicrotasks() // poll 2, empty
    expect(c.getSnapshot().nextDelayMs).toBe(800)
    await sched.advance(800); await flushMicrotasks() // poll 3, got delta
    expect(c.getSnapshot().nextDelayMs).toBe(500) // reset
    expect(c.getSnapshot().lastSeq).toBe(1)
    expect(c.getSnapshot().phase).toBe('streaming')

    await sched.advance(500); await flushMicrotasks() // poll 4, empty after reset
    expect(c.getSnapshot().nextDelayMs).toBe(800)

    c.dispose()
  })

  it('dedupes by afterSeq: ignores seq <= lastSeq and does not re-emit', async () => {
    const sched = createFakeScheduler()
    const seen: number[] = []
    const deltas: string[] = []
    let step = 0
    const pollFn = vi.fn(async () => {
      step += 1
      if (step === 1) {
        return { events: [
          { turnId: 7, seq: 1, type: 'delta', payload: { text: 'A' } },
          { turnId: 7, seq: 2, type: 'delta', payload: { text: 'B' } },
        ] }
      }
      if (step === 2) {
        // duplicate + old + one new
        return { events: [
          { turnId: 7, seq: 1, type: 'delta', payload: { text: 'A-dup' } },
          { turnId: 7, seq: 2, type: 'delta', payload: { text: 'B-dup' } },
          { turnId: 7, seq: 3, type: 'delta', payload: { text: 'C' } },
        ] }
      }
      return { events: [{ turnId: 7, seq: 3, type: 'delta', payload: { text: 'C-dup' } }] }
    })

    const c = createTurnPollingController({
      pollFn,
      scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any },
      onEvent: (e) => seen.push(e.seq),
      onDelta: (t) => deltas.push(t),
    })

    c.start(7, 0)
    await sched.advance(0); await flushMicrotasks()
    await sched.advance(500); await flushMicrotasks()
    await sched.advance(500); await flushMicrotasks()

    expect(seen).toEqual([1, 2, 3])
    expect(deltas).toEqual(['A', 'B', 'C'])
    expect(c.getSnapshot().lastSeq).toBe(3)
    c.dispose()
  })

  it('stops timer on terminal done (completed)', async () => {
    const sched = createFakeScheduler()
    const pollFn = vi.fn(async () => ({ events: [{ turnId: 1, seq: 1, type: 'done', payload: { status: 'completed' } }] }))
    const c = createTurnPollingController({ pollFn, scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any } })
    c.start(1, 0)
    await sched.advance(0); await flushMicrotasks()
    expect(c.getSnapshot().phase).toBe('completed')
    expect(c.isTerminal()).toBe(true)
    expect(sched.pendingCount()).toBe(0)
    await sched.advance(5000); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(1)
  })

  it('stops timer on terminal failed', async () => {
    const sched = createFakeScheduler()
    const pollFn = vi.fn(async () => ({ events: [{ turnId: 2, seq: 1, type: 'done', payload: { status: 'failed', message: 'boom' } }] }))
    const c = createTurnPollingController({ pollFn, scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any } })
    c.start(2, 0)
    await sched.advance(0); await flushMicrotasks()
    expect(c.getSnapshot().phase).toBe('failed')
    expect(sched.pendingCount()).toBe(0)
  })

  it('stops timer on terminal cancelled', async () => {
    const sched = createFakeScheduler()
    const pollFn = vi.fn(async () => ({ events: [{ turnId: 3, seq: 1, type: 'done', payload: { status: 'cancelled' } }] }))
    const c = createTurnPollingController({ pollFn, scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any } })
    c.start(3, 0)
    await sched.advance(0); await flushMicrotasks()
    expect(c.getSnapshot().phase).toBe('cancelled')
    expect(sched.pendingCount()).toBe(0)
  })

  it('stops timer on error event', async () => {
    const sched = createFakeScheduler()
    const pollFn = vi.fn(async () => ({ events: [{ turnId: 4, seq: 2, type: 'error', payload: { code: 'AI_UPSTREAM_ERROR', message: 'bad' } }] }))
    const c = createTurnPollingController({ pollFn, scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any } })
    c.start(4, 0)
    await sched.advance(0); await flushMicrotasks()
    expect(c.getSnapshot().phase).toBe('failed')
    expect(c.getSnapshot().lastSeq).toBe(2)
    expect(sched.pendingCount()).toBe(0)
  })
})

describe('turn-polling failure backoff', () => {
  it('uses exponential backoff on failures up to 5000ms and sets reconnecting', async () => {
    const sched = createFakeScheduler()
    const pollFn = vi.fn(async () => { throw { code: 'NETWORK_ERROR', message: 'net down' } })
    const c = createTurnPollingController({ pollFn, scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any } })
    c.start(9, 5)

    await sched.advance(0); await flushMicrotasks() // fail 1
    expect(c.getSnapshot().phase).toBe('reconnecting')
    expect(c.getSnapshot().failureCount).toBe(1)
    expect(c.getSnapshot().nextDelayMs).toBe(500)

    await sched.advance(500); await flushMicrotasks() // fail 2
    expect(c.getSnapshot().failureCount).toBe(2)
    expect(c.getSnapshot().nextDelayMs).toBe(1000)

    await sched.advance(1000); await flushMicrotasks() // fail 3
    expect(c.getSnapshot().failureCount).toBe(3)
    expect(c.getSnapshot().nextDelayMs).toBe(2000)

    await sched.advance(2000); await flushMicrotasks() // fail 4
    expect(c.getSnapshot().failureCount).toBe(4)
    expect(c.getSnapshot().nextDelayMs).toBe(4000)

    await sched.advance(4000); await flushMicrotasks() // fail 5
    expect(c.getSnapshot().failureCount).toBe(5)
    expect(c.getSnapshot().nextDelayMs).toBe(5000)

    await sched.advance(5000); await flushMicrotasks() // fail 6 capped
    expect(c.getSnapshot().failureCount).toBe(6)
    expect(c.getSnapshot().nextDelayMs).toBe(5000)

    c.dispose()
  })
})

describe('backoff helpers', () => {
  it('nextEmptyPollDelayMs follows sequence and caps', () => {
    expect(nextEmptyPollDelayMs(0)).toBe(500)
    expect(nextEmptyPollDelayMs(500)).toBe(800)
    expect(nextEmptyPollDelayMs(800)).toBe(1000)
    expect(nextEmptyPollDelayMs(1000)).toBe(1400)
    expect(nextEmptyPollDelayMs(1400)).toBe(2000)
    expect(nextEmptyPollDelayMs(2000)).toBe(2000)
    expect(nextEmptyPollDelayMs(9999)).toBe(2000)
  })

  it('nextFailureDelayMs is exponential and capped at 5000', () => {
    expect(nextFailureDelayMs(1)).toBe(500)
    expect(nextFailureDelayMs(2)).toBe(1000)
    expect(nextFailureDelayMs(3)).toBe(2000)
    expect(nextFailureDelayMs(4)).toBe(4000)
    expect(nextFailureDelayMs(5)).toBe(5000)
    expect(nextFailureDelayMs(6)).toBe(5000)
  })

  it('exports backoff constants for callers', () => {
    expect(POLL_INTERVAL_MS).toBe(500)
    expect([...POLL_BACKOFF_SEQUENCE_MS]).toEqual([500, 800, 1000, 1400, 2000])
  })
})
