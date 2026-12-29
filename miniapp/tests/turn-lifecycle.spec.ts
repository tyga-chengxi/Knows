import { describe, it, expect, vi } from 'vitest'
import { createTurnPollingController } from '../src/composables/useTurnPolling'

type TimerEntry = { id: number; fn: () => void; ms: number; active: boolean }

function createFakeScheduler() {
  let nextId = 1
  const timers: TimerEntry[] = []
  return {
    setTimeout(fn: () => void, ms: number) {
      const entry: TimerEntry = { id: nextId++, fn, ms, active: true }
      timers.push(entry)
      return entry.id
    },
    clearTimeout(id: any) {
      const t = timers.find(x => x.id === id)
      if (t) t.active = false
    },
    async advance(ms: number) {
      let remaining = ms
      let guard = 0
      while (guard++ < 200) {
        const active = timers.filter(t => t.active).sort((a, b) => a.ms - b.ms)
        if (active.length === 0) break
        const next = active[0]
        if (next.ms > remaining) {
          for (const t of timers) if (t.active) t.ms -= remaining
          remaining = 0
          break
        }
        remaining -= next.ms
        const delta = next.ms
        for (const t of timers) if (t.active) t.ms -= delta
        next.active = false
        timers.splice(timers.indexOf(next), 1)
        await next.fn()
      }
      if (remaining > 0) {
        for (const t of timers) if (t.active) t.ms -= remaining
      }
    },
    pendingCount() { return timers.filter(t => t.active).length },
    pending() { return timers.filter(t => t.active).map(t => ({ id: t.id, ms: t.ms })) },
  }
}

function flushMicrotasks() {
  return Promise.resolve().then(() => Promise.resolve())
}

describe('turn lifecycle (onHide/onShow/dispose)', () => {
  it('pause() onHide stops further polling ticks', async () => {
    const sched = createFakeScheduler()
    const pollFn = vi.fn(async () => ({ events: [] }))
    const c = createTurnPollingController({ pollFn, scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any } })

    c.start(10, 0)
    await sched.advance(0); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(1)

    // onHide
    c.pause()
    expect(c.getSnapshot().paused).toBe(true)
    expect(sched.pendingCount()).toBe(0)

    // time passes while hidden - no polls
    await sched.advance(5000); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(1)
  })

  it('resume() onShow immediately catches up by lastSeq', async () => {
    const sched = createFakeScheduler()
    const seenAfterSeq: number[] = []
    let step = 0
    const pollFn = vi.fn(async (_turnId: number, opts: { afterSeq: number }) => {
      seenAfterSeq.push(opts.afterSeq)
      step += 1
      if (step === 1) return { events: [{ turnId: 10, seq: 1, type: 'delta', payload: { text: 'hello' } }] }
      if (step === 2) return { events: [{ turnId: 10, seq: 2, type: 'delta', payload: { text: ' world' } }] }
      return { events: [] }
    })
    const c = createTurnPollingController({ pollFn, scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any } })

    c.start(10, 0)
    await sched.advance(0); await flushMicrotasks() // poll #1, got seq=1
    expect(c.getSnapshot().lastSeq).toBe(1)

    // onHide before next scheduled poll
    c.pause()
    expect(sched.pendingCount()).toBe(0)

    // simulate events happening on server while hidden (we don't know yet)
    await sched.advance(3000); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(1)

    // onShow -> immediate catch-up using lastSeq=1
    c.resume()
    expect(c.getSnapshot().paused).toBe(false)
    // immediate schedule (delay 0)
    expect(sched.pendingCount()).toBe(1)
    expect(sched.pending()[0].ms).toBe(0)

    await sched.advance(0); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(2)
    expect(seenAfterSeq).toEqual([0, 1]) // second poll asked afterSeq=1
    expect(c.getSnapshot().lastSeq).toBe(2)
  })

  it('dispose() / unmount clears all timers and prevents further polling', async () => {
    const sched = createFakeScheduler()
    const pollFn = vi.fn(async () => ({ events: [] }))
    const c = createTurnPollingController({ pollFn, scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any } })

    c.start(55, 0)
    await sched.advance(0); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(1)
    expect(sched.pendingCount()).toBe(1) // next poll scheduled

    // unmount/dispose
    c.dispose()
    expect(c.getSnapshot().disposed).toBe(true)
    expect(sched.pendingCount()).toBe(0)

    await sched.advance(60_000); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(1)

    // calling resume/start after dispose is a no-op
    c.resume()
    c.start(55, 0)
    await sched.advance(0); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(1)
    expect(sched.pendingCount()).toBe(0)
  })

  it('resume() is a no-op when not paused, and pause() is a no-op when already paused', async () => {
    const sched = createFakeScheduler()
    const pollFn = vi.fn(async () => ({ events: [] }))
    const c = createTurnPollingController({ pollFn, scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any } })

    c.start(1, 0)
    await sched.advance(0); await flushMicrotasks()
    const before = pollFn.mock.calls.length
    c.resume() // not paused
    await sched.advance(0); await flushMicrotasks()
    expect(pollFn.mock.calls.length).toBe(before) // no extra immediate poll

    c.pause()
    c.pause() // double pause safe
    expect(c.getSnapshot().paused).toBe(true)
    expect(sched.pendingCount()).toBe(0)
    c.dispose()
  })

  it('resume() does nothing after terminal state', async () => {
    const sched = createFakeScheduler()
    const pollFn = vi.fn(async () => ({ events: [{ turnId: 1, seq: 1, type: 'done', payload: { status: 'completed' } }] }))
    const c = createTurnPollingController({ pollFn, scheduler: { setTimeout: sched.setTimeout as any, clearTimeout: sched.clearTimeout as any } })
    c.start(1, 0)
    await sched.advance(0); await flushMicrotasks()
    expect(c.getSnapshot().phase).toBe('completed')

    c.pause()
    c.resume()
    await sched.advance(0); await flushMicrotasks()
    expect(pollFn).toHaveBeenCalledTimes(1)
    expect(sched.pendingCount()).toBe(0)
  })
})
