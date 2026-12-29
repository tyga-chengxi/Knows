/**
 * Resume upload + analysis polling composable (M4 S3).
 * - Pre-validates file type/size (PDF/DOCX, <=10MB).
 * - Uploads, then polls analysis status until terminal (1/2) or timeout/dispose.
 * - Dedupe: no overlapping poll requests; same terminal state not re-applied.
 * - Cleanup: dispose() / onUnmounted() clears timers.
 */
import { ref, computed, onUnmounted } from 'vue'
import type { ResumeListItem, ResumeAnalysis, UploadResumeInput, UploadResumeResult } from '../services/resume'
import {
  RESUME_MAX_BYTES,
  getFileExtension,
  validateResumeFileMeta,
  uploadResume as uploadResumeApi,
  getResumeAnalysis as getResumeAnalysisApi,
  getResumeDetail as getResumeDetailApi,
  listResumes as listResumesApi,
  deleteResume as deleteResumeApi,
  retryResumeAnalysis as retryResumeAnalysisApi,
} from '../services/resume'
import { mapApiError, type KnowsErrorView } from '../utils/error-map'

export type ResumePhase = 'idle' | 'uploading' | 'analyzing' | 'done' | 'failed'

export interface ResumeUploadOptions {
  pollIntervalMs?: number
  maxPollAttempts?: number
  uploadFn?: (input: UploadResumeInput) => Promise<UploadResumeResult>
  getAnalysisFn?: (analysisId: number | string) => Promise<ResumeAnalysis>
  getDetailFn?: (resumeId: number | string) => Promise<ResumeListItem>
  listFn?: typeof listResumesApi
  deleteFn?: (resumeId: number | string) => Promise<void>
  retryFn?: (analysisId: number | string) => Promise<void>
  scheduler?: { setTimeout: (fn: () => void, ms: number) => any; clearTimeout: (id: any) => void }
}

export interface PickedResumeFile {
  path: string
  name: string
  size?: number
}

export function isTerminalAnalysisStatus(status: unknown): boolean {
  return status === '1' || status === 1 || status === '2' || status === 2
}

export function normalizeAnalysisStatus(status: unknown): '0' | '1' | '2' | '' {
  if (status === '0' || status === 0) return '0'
  if (status === '1' || status === 1) return '1'
  if (status === '2' || status === 2) return '2'
  return ''
}

export function formatFileSize(size?: number | null): string {
  if (size == null || !Number.isFinite(Number(size))) return '-'
  const n = Number(size)
  if (n < 1024) return `${n} B`
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`
  return `${(n / 1024 / 1024).toFixed(2)} MB`
}

export function analysisStatusLabel(status: unknown): string {
  const s = normalizeAnalysisStatus(status)
  if (s === '0') return '解析中'
  if (s === '1') return '已生成'
  if (s === '2') return '分析失败'
  return '未分析'
}

export function splitSkillTags(tags: unknown): string[] {
  if (Array.isArray(tags)) return tags.map((t) => String(t).trim()).filter(Boolean)
  return String(tags || '').split(',').map((t) => t.trim()).filter(Boolean)
}

export function useResumeUpload(options: ResumeUploadOptions = {}) {
  const pollIntervalMs = Math.max(300, Number(options.pollIntervalMs) || 2000)
  const maxPollAttempts = Math.max(1, Number(options.maxPollAttempts) || 75)
  const uploadFn = options.uploadFn || uploadResumeApi
  const getAnalysisFn = options.getAnalysisFn || getResumeAnalysisApi
  const getDetailFn = options.getDetailFn || getResumeDetailApi
  const listFn = options.listFn || listResumesApi
  const deleteFn = options.deleteFn || deleteResumeApi
  const retryFn = options.retryFn || retryResumeAnalysisApi
  const scheduler = options.scheduler || {
    setTimeout: (fn: () => void, ms: number) => setTimeout(fn, ms),
    clearTimeout: (id: any) => clearTimeout(id),
  }

  const phase = ref<ResumePhase>('idle')
  const loadingList = ref(false)
  const listError = ref('')
  const resumes = ref<ResumeListItem[]>([])
  const total = ref(0)

  const selectedFile = ref<PickedResumeFile | null>(null)
  const fileError = ref('')

  const currentResumeId = ref<number | null>(null)
  const currentAnalysisId = ref<number | null>(null)
  const detail = ref<ResumeListItem | null>(null)
  const analysis = ref<ResumeAnalysis | null>(null)
  const actionError = ref<KnowsErrorView | null>(null)
  const actionMessage = ref('')

  const pollAttempts = ref(0)
  const polling = ref(false)
  const inFlight = ref(false)
  const disposed = ref(false)
  let timer: any = null
  let activePollKey = ''

  const isBusy = computed(() => phase.value === 'uploading' || phase.value === 'analyzing')
  const canUpload = computed(() => !!selectedFile.value && !fileError.value && phase.value !== 'uploading')

  function clearTimer(): void {
    if (timer != null) {
      scheduler.clearTimeout(timer)
      timer = null
    }
  }

  function resetActionState(): void {
    actionError.value = null
    actionMessage.value = ''
  }

  function setError(err: unknown, fallback: string): KnowsErrorView {
    const view = mapApiError(err, fallback)
    actionError.value = view
    return view
  }

  function validatePickedFile(file: PickedResumeFile | null): string {
    if (!file) return '请先选择简历文件'
    const msg = validateResumeFileMeta(file.name, file.size)
    return msg || ''
  }

  function pickFile(file: PickedResumeFile | null): string | null {
    selectedFile.value = file
    const msg = validatePickedFile(file)
    fileError.value = msg === '请先选择简历文件' ? '' : msg
    return fileError.value || null
  }

  function clearPickedFile(): void {
    selectedFile.value = null
    fileError.value = ''
  }

  async function refreshList(pageNum = 1, pageSize = 20): Promise<void> {
    loadingList.value = true
    listError.value = ''
    try {
      const res = await listFn({ pageNum, pageSize })
      resumes.value = Array.isArray(res?.rows) ? res.rows : []
      total.value = Number(res?.total) || resumes.value.length
    } catch (err) {
      listError.value = mapApiError(err, '简历列表加载失败，请重试').message
      resumes.value = []
      total.value = 0
    } finally {
      loadingList.value = false
    }
  }

  async function loadDetail(resumeId: number | string): Promise<ResumeListItem | null> {
    try {
      const d = await getDetailFn(resumeId)
      detail.value = d
      return d
    } catch (err) {
      setError(err, '简历详情加载失败')
      return null
    }
  }

  function stopPolling(): void {
    activePollKey = ''
    polling.value = false
    inFlight.value = false
    clearTimer()
  }

  function dispose(): void {
    if (disposed.value) return
    disposed.value = true
    stopPolling()
  }

  function schedulePoll(delayMs: number): void {
    if (disposed.value || !polling.value) return
    clearTimer()
    timer = scheduler.setTimeout(() => { void pollOnce() }, Math.max(0, delayMs))
  }

  async function pollOnce(): Promise<void> {
    if (disposed.value || !polling.value) return
    const analysisId = currentAnalysisId.value
    const resumeId = currentResumeId.value
    if (!analysisId || !resumeId) { stopPolling(); return }
    if (inFlight.value) return // dedupe overlapping polls
    const key = `${resumeId}:${analysisId}`
    if (activePollKey !== key) return
    if (pollAttempts.value >= maxPollAttempts) {
      stopPolling()
      phase.value = 'failed'
      actionError.value = { code: 'POLL_TIMEOUT', message: '分析超时，请稍后刷新或重试', traceId: '', retryable: true }
      return
    }
    inFlight.value = true
    pollAttempts.value += 1
    try {
      const a = await getAnalysisFn(analysisId)
      if (disposed.value || activePollKey !== key) return
      analysis.value = a
      const status = normalizeAnalysisStatus(a?.status)
      if (status === '1' || status === '2') {
        // terminal: refresh detail once for full report/tags/score
        const d = await getDetailFn(resumeId)
        if (disposed.value || activePollKey !== key) return
        detail.value = d
        analysis.value = { ...a, status: d?.analysisStatus ?? a?.status, score: d?.score ?? a?.score, skillTags: d?.skillTags ?? a?.skillTags, report: d?.report ?? a?.report, errorMsg: d?.analysisError ?? a?.errorMsg }
        stopPolling()
        phase.value = status === '1' ? 'done' : 'failed'
        actionMessage.value = status === '1' ? '简历分析完成' : ''
        if (status === '2') {
          actionError.value = { code: 'ANALYSIS_FAILED', message: (d?.analysisError as string) || a?.errorMsg || '简历分析失败，可重试', traceId: '', retryable: true }
        }
        return
      }
      // still running
      phase.value = 'analyzing'
      schedulePoll(pollIntervalMs)
    } catch (err) {
      if (disposed.value || activePollKey !== key) return
      // transient poll error: keep polling, but surface soft hint
      actionError.value = mapApiError(err, '分析状态获取失败，正在重试')
      schedulePoll(pollIntervalMs)
    } finally {
      inFlight.value = false
    }
  }

  function startPolling(resumeId: number, analysisId: number): void {
    stopPolling()
    currentResumeId.value = resumeId
    currentAnalysisId.value = analysisId
    activePollKey = `${resumeId}:${analysisId}`
    polling.value = true
    pollAttempts.value = 0
    phase.value = 'analyzing'
    schedulePoll(0)
  }

  async function submitUpload(extra: { resumeName?: string; targetCareerId?: number | null; targetJd?: string } = {}): Promise<UploadResumeResult | null> {
    const msg = validatePickedFile(selectedFile.value)
    if (msg) {
      fileError.value = msg === '请先选择简历文件' ? '' : msg
      actionError.value = { code: 'INVALID_FILE', message: msg, traceId: '', retryable: false }
      return null
    }
    const file = selectedFile.value as PickedResumeFile
    resetActionState()
    phase.value = 'uploading'
    try {
      const result = await uploadFn({
        filePath: file.path,
        fileName: file.name,
        resumeName: extra.resumeName,
        targetCareerId: extra.targetCareerId,
        targetJd: extra.targetJd,
      })
      actionMessage.value = '上传成功，正在分析简历'
      phase.value = 'analyzing'
      // preload detail shell then poll
      detail.value = { resumeId: result.resumeId, resumeName: extra.resumeName || file.name, analysisId: result.analysisId, analysisStatus: '0' }
      startPolling(result.resumeId, result.analysisId)
      // refresh list in background
      void refreshList()
      return result
    } catch (err) {
      phase.value = 'failed'
      setError(err, '上传失败，请稍后重试')
      return null
    }
  }

  async function openResume(resumeId: number | string): Promise<void> {
    resetActionState()
    const id = Number(resumeId)
    if (!Number.isInteger(id) || id <= 0) return
    const d = await loadDetail(id)
    if (!d) return
    currentResumeId.value = id
    currentAnalysisId.value = typeof d.analysisId === 'number' ? d.analysisId : (Number(d.analysisId) || null)
    const status = normalizeAnalysisStatus(d.analysisStatus)
    if (status === '0' && currentAnalysisId.value) {
      startPolling(id, currentAnalysisId.value)
    } else {
      stopPolling()
      phase.value = status === '1' ? 'done' : status === '2' ? 'failed' : 'idle'
      if (status === '2') {
        actionError.value = { code: 'ANALYSIS_FAILED', message: d.analysisError || '简历分析失败，可重试', traceId: '', retryable: true }
      }
    }
  }

  async function retryCurrentAnalysis(): Promise<boolean> {
    const analysisId = currentAnalysisId.value
    const resumeId = currentResumeId.value
    if (!analysisId || !resumeId) return false
    resetActionState()
    try {
      await retryFn(analysisId)
      phase.value = 'analyzing'
      actionMessage.value = '已提交重新生成'
      if (detail.value) detail.value = { ...detail.value, analysisStatus: '0', analysisError: '' }
      startPolling(resumeId, analysisId)
      return true
    } catch (err) {
      setError(err, '重试失败，请稍后再试')
      return false
    }
  }

  async function removeResume(resumeId: number | string): Promise<boolean> {
    resetActionState()
    try {
      await deleteFn(resumeId)
      actionMessage.value = '删除成功'
      if (Number(currentResumeId.value) === Number(resumeId)) {
        stopPolling()
        currentResumeId.value = null
        currentAnalysisId.value = null
        detail.value = null
        analysis.value = null
        phase.value = 'idle'
      }
      await refreshList()
      return true
    } catch (err) {
      setError(err, '删除失败，请稍后重试')
      return false
    }
  }

  onUnmounted(dispose)

  return {
    // state
    phase, loadingList, listError, resumes, total,
    selectedFile, fileError, currentResumeId, currentAnalysisId, detail, analysis,
    actionError, actionMessage, pollAttempts, polling, isBusy, canUpload,
    // constants/helpers
    maxFileBytes: RESUME_MAX_BYTES,
    allowedExtensions: ['pdf', 'docx'] as const,
    // actions
    pickFile, clearPickedFile, refreshList, loadDetail, openResume,
    submitUpload, retryCurrentAnalysis, removeResume,
    startPolling, stopPolling, dispose,
    // exposed for tests
    validatePickedFile, getFileExtension,
  }
}
