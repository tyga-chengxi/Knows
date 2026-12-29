/**
 * ASR (一句话语音识别) service for Knows miniapp (M4 S4).
 *
 * Constraints (backend hard rules, mirrored on client for early feedback):
 * - 16kHz / mono / 16bit WAV preferred (sampleRate=16000, numberOfChannels=1, format=wav)
 * - min duration 1s, max duration 60s
 * - max file size 2MB (backend hard limit) and local pre-check aligned
 * - temp file MUST be deleted in finally, no matter upload success or failure
 *
 * D-M4-4: prefer WAV; if WAV unsupported on device, mark degraded and only allow
 * a whitelisted controlled format, otherwise prompt user to switch to text input.
 * Never allow arbitrary file upload.
 */

export const ASR_ENDPOINT = '/knows/asr/recognize'

export const ASR_PREFERRED_FORMAT = 'wav' as const
export const ASR_ALLOWED_DEGRADED_FORMATS = ['mp3', 'aac', 'pcm'] as const
export type AsrAllowedFormat = typeof ASR_PREFERRED_FORMAT | (typeof ASR_ALLOWED_DEGRADED_FORMATS)[number]

export const ASR_CONSTRAINTS = {
  sampleRate: 16000,
  numberOfChannels: 1,
  bitDepth: 16,
  format: ASR_PREFERRED_FORMAT,
  minDurationMs: 1000,
  maxDurationMs: 60_000,
  maxFileSizeBytes: 2 * 1024 * 1024
} as const

export interface AsrRecordingMeta {
  sampleRate: number
  numberOfChannels: number
  /** 16 for 16bit PCM WAV. */
  bitDepth?: number
  /** 'wav' | 'mp3' | 'aac' | 'pcm' */
  format: string
  /** Recording duration in milliseconds. */
  durationMs: number
  /** File size in bytes. */
  fileSizeBytes: number
  /** Whether current recording used degraded (non-WAV) mode. */
  degraded?: boolean
}

export type AsrValidationCode =
  | 'OK'
  | 'INVALID_SAMPLE_RATE'
  | 'INVALID_CHANNELS'
  | 'INVALID_BIT_DEPTH'
  | 'INVALID_FORMAT'
  | 'DURATION_TOO_SHORT'
  | 'DURATION_TOO_LONG'
  | 'FILE_TOO_LARGE'

export interface AsrValidationResult {
  ok: boolean
  code: AsrValidationCode
  message: string
}

const OK: AsrValidationResult = { ok: true, code: 'OK', message: '' }

function fail(code: AsrValidationCode, message: string): AsrValidationResult {
  return { ok: false, code, message }
}

function normalizeFormat(format: unknown): string {
  return typeof format === 'string' ? format.trim().toLowerCase() : ''
}

export function isWhitelistedAsrFormat(format: unknown): format is AsrAllowedFormat {
  const f = normalizeFormat(format)
  return f === ASR_PREFERRED_FORMAT || (ASR_ALLOWED_DEGRADED_FORMATS as readonly string[]).includes(f)
}

/** Pure validation for recorder/file metadata before upload. */
export function validateAsrRecording(meta: AsrRecordingMeta): AsrValidationResult {
  const format = normalizeFormat(meta.format)
  if (!isWhitelistedAsrFormat(format)) {
    return fail('INVALID_FORMAT', '当前录音格式不支持，请使用 WAV 格式或切换文字输入')
  }

  if (!Number.isFinite(meta.sampleRate) || meta.sampleRate !== ASR_CONSTRAINTS.sampleRate) {
    return fail('INVALID_SAMPLE_RATE', '录音采样率需为 16kHz，请重新录音或切换文字输入')
  }
  if (!Number.isFinite(meta.numberOfChannels) || meta.numberOfChannels !== ASR_CONSTRAINTS.numberOfChannels) {
    return fail('INVALID_CHANNELS', '录音需为单声道，请重新录音或切换文字输入')
  }

  // bitDepth is mandatory for WAV; for degraded whitelisted formats we allow unknown bitDepth
  // only when format itself is explicitly whitelisted (controlled downgrade path).
  if (format === ASR_PREFERRED_FORMAT) {
    if (meta.bitDepth !== ASR_CONSTRAINTS.bitDepth) {
      return fail('INVALID_BIT_DEPTH', '录音需为 16bit WAV 格式，请重新录音')
    }
  } else {
    // degraded non-wav: if bitDepth is provided, enforce 16bit to avoid silent bad payloads.
    if (meta.bitDepth !== undefined && meta.bitDepth !== ASR_CONSTRAINTS.bitDepth) {
      return fail('INVALID_BIT_DEPTH', '录音位深需为 16bit，请重新录音或切换文字输入')
    }
  }

  if (!Number.isFinite(meta.durationMs) || meta.durationMs < ASR_CONSTRAINTS.minDurationMs) {
    return fail('DURATION_TOO_SHORT', '录音时间太短，请至少录制 1 秒')
  }
  if (meta.durationMs > ASR_CONSTRAINTS.maxDurationMs) {
    return fail('DURATION_TOO_LONG', '录音时间过长，请控制在 60 秒以内')
  }
  if (!Number.isFinite(meta.fileSizeBytes) || meta.fileSizeBytes <= 0) {
    return fail('FILE_TOO_LARGE', '录音文件无效，请重新录音')
  }
  if (meta.fileSizeBytes > ASR_CONSTRAINTS.maxFileSizeBytes) {
    return fail('FILE_TOO_LARGE', '录音文件过大，请控制在 2MB 以内')
  }
  return OK
}

export interface RecorderFormatSupport {
  wav?: boolean
  mp3?: boolean
  aac?: boolean
  pcm?: boolean
}

export interface RecordingStrategy {
  format: AsrAllowedFormat
  degraded: boolean
  /** User-facing notice when degraded or unsupported. */
  notice: string
}

/**
 * D-M4-4: prefer WAV; if unavailable fall back to a whitelisted controlled format.
 * If nothing usable is supported, return null with a text-input notice.
 */
export function resolveRecordingStrategy(support: RecorderFormatSupport = {}): RecordingStrategy | null {
  if (support.wav !== false) {
    // Default to WAV when unknown (optimistic) or explicitly supported.
    return { format: 'wav', degraded: false, notice: '' }
  }
  for (const fmt of ASR_ALLOWED_DEGRADED_FORMATS) {
    if (support[fmt]) {
      return {
        format: fmt,
        degraded: true,
        notice: `当前设备不支持 WAV 录音，已降级为 ${fmt.toUpperCase()} 格式；若识别失败请切换文字输入`
      }
    }
  }
  return null
}

export function getUnsupportedRecordingNotice(): string {
  return '当前设备不支持合规录音格式，请切换文字输入'
}

export function buildRecorderOptions(strategy: RecordingStrategy): Record<string, unknown> {
  return {
    duration: ASR_CONSTRAINTS.maxDurationMs,
    sampleRate: ASR_CONSTRAINTS.sampleRate,
    numberOfChannels: ASR_CONSTRAINTS.numberOfChannels,
    encodeBitRate: 256000,
    format: strategy.format,
    frameSize: 50
  }
}

export interface AsrUploadResult {
  text: string
  sessionId?: string
  raw?: unknown
}

export interface UniUploadResponse {
  statusCode: number
  data: unknown
}

export type UniUploadFile = (options: {
  url: string
  filePath: string
  name: string
  formData?: Record<string, any>
  header?: Record<string, string>
  success?: (res: UniUploadResponse) => void
  fail?: (err: any) => void
}) => { abort?: () => void } | void

export type RemoveTempFile = (filePath: string) => Promise<void> | void

export interface AsrUploadDeps {
  uploadFile?: UniUploadFile
  removeTempFile?: RemoveTempFile
  getAccessToken?: () => string | null | undefined
  baseUrl?: string
  buildTraceId?: () => string
}

function defaultTraceId(): string {
  return `mp-asr-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`
}

export function createUniTempFileRemover(): RemoveTempFile {
  return (filePath: string) => new Promise<void>((resolve) => {
    if (!filePath) { resolve(); return }
    try {
      const fm = (uni as any)?.getFileSystemManager?.()
      if (fm && typeof fm.unlink === 'function') {
        fm.unlink({ filePath, success: () => resolve(), fail: () => resolve() })
        return
      }
    } catch { /* ignore */ }
    resolve()
  })
}

function joinUrl(baseUrl: string, url: string): string {
  if (/^https?:\/\//i.test(url)) return url
  const base = (baseUrl || '').replace(/\/+$/, '')
  const path = url.startsWith('/') ? url : `/${url}`
  return `${base}${path}`
}

function parseUploadPayload(data: unknown): unknown {
  if (typeof data === 'string') {
    try { return JSON.parse(data) } catch { return data }
  }
  return data
}

function unwrapUploadPayload(payload: unknown): { text: string; sessionId?: string } {
  const p = (payload && typeof payload === 'object') ? (payload as Record<string, unknown>) : null
  if (!p) throw { code: 'ASR_INVALID_RESPONSE', message: '语音识别结果无效，请重试', traceId: '' }
  // AjaxResult numeric code
  if (typeof p.code === 'number') {
    if (p.code === 200 || p.code === 0) {
      const data = (p.data && typeof p.data === 'object') ? (p.data as Record<string, unknown>) : p
      const text = typeof data.text === 'string' ? data.text : ''
      if (!text.trim()) throw { code: 'ASR_EMPTY_RESULT', message: '未识别到有效语音，请重试或切换文字输入', traceId: '' }
      const sessionId = typeof data.sessionId === 'string' ? data.sessionId : undefined
      return { text, sessionId }
    }
    const msg = typeof p.msg === 'string' ? p.msg : (typeof p.message === 'string' ? p.message : '语音识别失败，请重试或改用文字输入')
    throw { code: String(p.code), message: msg, traceId: typeof p.traceId === 'string' ? p.traceId : '', httpStatus: p.code }
  }
  // direct data shape
  if (typeof p.text === 'string') {
    if (!p.text.trim()) throw { code: 'ASR_EMPTY_RESULT', message: '未识别到有效语音，请重试或切换文字输入', traceId: '' }
    return { text: p.text, sessionId: typeof p.sessionId === 'string' ? p.sessionId : undefined }
  }
  throw { code: 'ASR_INVALID_RESPONSE', message: '语音识别结果无效，请重试', traceId: typeof p.traceId === 'string' ? p.traceId : '' }
}

/**
 * Upload recorded audio for ASR. Validates metadata first, then uploads, and ALWAYS
 * deletes the temp file in finally (success or failure), including validation/upload errors.
 */
export async function uploadAsrAudio(
  filePath: string,
  meta: AsrRecordingMeta,
  options: { sessionId?: string | number } = {},
  deps: AsrUploadDeps = {}
): Promise<AsrUploadResult> {
  const removeTempFile = deps.removeTempFile ?? createUniTempFileRemover()
  try {
    const validation = validateAsrRecording(meta)
    if (!validation.ok) {
      throw { code: `ASR_${validation.code}`, message: validation.message, traceId: '' }
    }
    if (!filePath || typeof filePath !== 'string') {
      throw { code: 'ASR_INVALID_FILE', message: '录音文件不存在，请重新录音', traceId: '' }
    }

    const uploadFile = deps.uploadFile ?? ((uni as any)?.uploadFile?.bind?.(uni) as UniUploadFile | undefined)
    if (typeof uploadFile !== 'function') {
      throw { code: 'ASR_UNAVAILABLE', message: '当前环境不支持语音上传，请切换文字输入', traceId: '' }
    }

    const baseUrl = deps.baseUrl ?? ''
    const url = joinUrl(baseUrl, ASR_ENDPOINT)
    const traceId = (deps.buildTraceId ?? defaultTraceId)()
    const token = deps.getAccessToken?.() ?? null
    const header: Record<string, string> = {
      'X-Client-Type': 'mini_program',
      'X-Trace-Id': traceId
    }
    if (token) header['Authorization'] = `Bearer ${token}`

    const formData: Record<string, any> = {}
    if (options.sessionId !== undefined && options.sessionId !== null && options.sessionId !== '') {
      formData.sessionId = String(options.sessionId)
    }

    const res = await new Promise<UniUploadResponse>((resolve, reject) => {
      uploadFile({
        url,
        filePath,
        name: 'file',
        formData,
        header,
        success: (r) => resolve(r),
        fail: (err) => reject({
          code: 'NETWORK_ERROR',
          message: typeof err?.errMsg === 'string' ? err.errMsg : '语音上传失败，请重试或切换文字输入',
          traceId
        })
      })
    })

    const payload = parseUploadPayload(res.data)
    if (res.statusCode >= 200 && res.statusCode < 300) {
      const out = unwrapUploadPayload(payload)
      return { ...out, raw: payload }
    }
    // Non-2xx: normalize message
    if (payload && typeof payload === 'object') {
      const p = payload as Record<string, unknown>
      const msg = typeof p.msg === 'string' ? p.msg : (typeof p.message === 'string' ? p.message : '语音识别失败，请重试或改用文字输入')
      const code = typeof p.code === 'string' ? p.code : String(p.code ?? res.statusCode)
      throw { code, message: msg, traceId: typeof p.traceId === 'string' ? p.traceId : traceId, httpStatus: res.statusCode }
    }
    throw { code: String(res.statusCode), message: '语音识别失败，请重试或改用文字输入', traceId, httpStatus: res.statusCode }
  } finally {
    // Mandatory cleanup: temp file must be deleted regardless of success or failure.
    await Promise.resolve(removeTempFile(filePath))
  }
}
