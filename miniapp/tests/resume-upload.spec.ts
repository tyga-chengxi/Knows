import { describe, it, expect, vi } from 'vitest'
import { getFileExtension, isAllowedResumeFile, validateResumeFileMeta, RESUME_MAX_BYTES } from '../src/services/resume'
import { useResumeUpload, normalizeAnalysisStatus, isTerminalAnalysisStatus, formatFileSize } from '../src/composables/useResumeUpload'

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
      const t = timers.find((x) => x.id === id)
      if (t) t.active = false
    },
    async flush() {
      for (let guard = 0; guard < 50; guard++) {
        const idx = timers.findIndex((t) => t.active && t.ms <= 0)
        if (idx === -1) break
        const t = timers[idx]
        t.active = false
        timers.splice(idx, 1)
        await t.fn()
      }
    },
    advance(ms: number) {
      for (const t of timers) if (t.active) t.ms -= ms
    },
    get pending() {
      return timers.filter((t) => t.active).length
    },
  }
}
function flushMicrotasks() {
  return Promise.resolve().then(() => Promise.resolve()).then(() => Promise.resolve())
}

function deferred<T>() {
  let resolve!: (v: T) => void
  let reject!: (e: unknown) => void
  const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej })
  return { promise, resolve, reject }
}

describe('resume file validation', () => {
  it('accepts pdf/docx and rejects others', () => {
    expect(getFileExtension('a.PDF')).toBe('pdf')
    expect(getFileExtension('b.docx')).toBe('docx')
    expect(isAllowedResumeFile('a.pdf')).toBe(true)
    expect(isAllowedResumeFile('a.docx')).toBe(true)
    expect(isAllowedResumeFile('a.png')).toBe(false)
    expect(isAllowedResumeFile('a.exe')).toBe(false)
    expect(isAllowedResumeFile('noext')).toBe(false)
  })

  it('enforces size limit and empty file', () => {
    expect(validateResumeFileMeta('a.pdf', 1024)).toBeNull()
    expect(validateResumeFileMeta('a.docx', RESUME_MAX_BYTES)).toBeNull()
    expect(validateResumeFileMeta('a.docx', RESUME_MAX_BYTES + 1)).toContain('10MB')
    expect(validateResumeFileMeta('a.pdf', 0)).toContain('不能为空')
    expect(validateResumeFileMeta('a.txt', 100)).toContain('PDF / DOCX')
  })

  it('formats sizes', () => {
    expect(formatFileSize(0)).toBe('0 B')
    expect(formatFileSize(1024)).toBe('1.0 KB')
    expect(formatFileSize(1024 * 1024)).toBe('1.00 MB')
  })
})

describe('analysis status helpers', () => {
  it('normalizes and detects terminal status', () => {
    expect(normalizeAnalysisStatus('0')).toBe('0')
    expect(normalizeAnalysisStatus(1)).toBe('1')
    expect(normalizeAnalysisStatus('2')).toBe('2')
    expect(normalizeAnalysisStatus(null)).toBe('')
    expect(isTerminalAnalysisStatus('1')).toBe(true)
    expect(isTerminalAnalysisStatus(2)).toBe(true)
    expect(isTerminalAnalysisStatus('0')).toBe(false)
  })
})

describe('useResumeUpload polling', () => {
  it('uploads then polls until terminal and stops', async () => {
    const scheduler = createFakeScheduler()
    const uploadFn = vi.fn().mockResolvedValue({ resumeId: 11, analysisId: 22 })
    const getAnalysisFn = vi.fn()
      .mockResolvedValueOnce({ analysisId: 22, status: '0' })
      .mockResolvedValueOnce({ analysisId: 22, status: '1', score: 8.5, skillTags: 'Java,Spring' })
    const getDetailFn = vi.fn().mockResolvedValue({
      resumeId: 11,
      analysisId: 22,
      analysisStatus: '1',
      score: 8.5,
      skillTags: 'Java,Spring',
      report: 'ok',
      resumeName: 'r.pdf',
    })
    const listFn = vi.fn().mockResolvedValue({ rows: [], total: 0 })

    const c = useResumeUpload({ scheduler, pollIntervalMs: 1000, uploadFn, getAnalysisFn, getDetailFn, listFn })
    c.pickFile({ path: '/tmp/a.pdf', name: 'a.pdf', size: 100 })
    const p = c.submitUpload()
    await p
    await scheduler.flush() // run immediate poll (first analysis)
    await flushMicrotasks()

    expect(uploadFn).toHaveBeenCalledTimes(1)
    expect(c.phase.value).toBe('analyzing')
    expect(getAnalysisFn).toHaveBeenCalledTimes(1)

    // advance to next poll
    scheduler.advance(1000)
    await scheduler.flush()
    await flushMicrotasks()

    expect(getAnalysisFn).toHaveBeenCalledTimes(2)
    expect(getDetailFn).toHaveBeenCalled()
    expect(c.phase.value).toBe('done')
    expect(c.detail.value?.analysisStatus).toBe('1')
    expect(scheduler.pending).toBe(0)

    // no extra polls after terminal
    scheduler.advance(5000)
    await scheduler.flush()
    expect(getAnalysisFn).toHaveBeenCalledTimes(2)
  })

  it('dedupes overlapping polls and stops on dispose', async () => {
    const scheduler = createFakeScheduler()
    const d = deferred<any>()
    const getAnalysisFn = vi.fn().mockReturnValue(d.promise)
    const getDetailFn = vi.fn().mockResolvedValue({ resumeId: 1, analysisId: 2, analysisStatus: '0' })
    const listFn = vi.fn().mockResolvedValue({ rows: [], total: 0 })
    const uploadFn = vi.fn().mockResolvedValue({ resumeId: 1, analysisId: 2 })

    const c = useResumeUpload({ scheduler, pollIntervalMs: 1000, uploadFn, getAnalysisFn, getDetailFn, listFn })
    c.pickFile({ path: '/tmp/a.pdf', name: 'a.pdf', size: 100 })
    const p = c.submitUpload()
    await p
    await scheduler.flush() // triggers first poll (in flight)

    expect(getAnalysisFn).toHaveBeenCalledTimes(1)
    // timer would be scheduled only after response; none while in-flight
    expect(scheduler.pending).toBe(0)

    // dispose while in flight should prevent further scheduling
    c.dispose()
    d.resolve({ analysisId: 2, status: '0' })
    await Promise.resolve()
    await scheduler.flush()

    scheduler.advance(5000)
    await scheduler.flush()
    expect(getAnalysisFn).toHaveBeenCalledTimes(1)
    expect(scheduler.pending).toBe(0)
  })

  it('rejects invalid file before upload', async () => {
    const uploadFn = vi.fn()
    const c = useResumeUpload({ uploadFn, listFn: vi.fn().mockResolvedValue({ rows: [], total: 0 }) })
    c.pickFile({ path: '/tmp/a.txt', name: 'a.txt', size: 100 })
    const res = await c.submitUpload()
    expect(res).toBeNull()
    expect(uploadFn).not.toHaveBeenCalled()
    expect(c.actionError.value?.message).toContain('PDF / DOCX')
  })
})



