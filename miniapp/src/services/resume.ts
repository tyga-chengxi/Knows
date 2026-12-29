/**
 * Resume service (M4 S3).
 * - List/detail/upload/analyze/poll/retry/delete.
 * - Upload uses uni.uploadFile (mini-program) with manual auth headers.
 * - 401 on upload triggers one refresh replay (reuses http.request refresh path).
 */
import { http, request, createTraceId, unwrapEnvelope, getHttpConfig } from './http'
import type { HttpErrorShape } from './http'
import { getAccessToken, getRefreshToken, setSession, clearSession } from '../stores/session'
import { API_ENDPOINTS } from '../contracts'

export type AnalysisStatus = '0' | '1' | '2' | 0 | 1 | 2 | null | undefined

export interface ResumeListItem {
  resumeId: number
  resumeName?: string
  fileName?: string
  fileType?: string
  fileSize?: number
  textLength?: number
  analysisId?: number | null
  analysisStatus?: AnalysisStatus
  score?: number | string | null
  skillTags?: string | null
  report?: string | null
  analysisError?: string | null
  targetCareerId?: number | null
  targetCareerName?: string | null
  createTime?: string
  updateTime?: string
  [key: string]: unknown
}

export interface ResumeListResult {
  rows: ResumeListItem[]
  total: number
  code?: number
  msg?: string
}

export interface ResumeAnalysis {
  analysisId?: number
  resumeId?: number
  userId?: number
  targetCareerId?: number | null
  targetJd?: string | null
  status?: AnalysisStatus
  score?: number | string | null
  report?: string | null
  skillTags?: string | null
  errorMsg?: string | null
  modelName?: string | null
  tokenUsage?: number | null
  createTime?: string
  updateTime?: string
  [key: string]: unknown
}

export interface UploadResumeResult {
  resumeId: number
  analysisId: number
}

export interface UploadResumeInput {
  filePath: string
  fileName: string
  resumeName?: string
  targetCareerId?: number | null
  targetJd?: string
}

const MAX_RESUME_BYTES = 10 * 1024 * 1024
const ALLOWED_EXTENSIONS = ['pdf', 'docx'] as const
export const RESUME_ALLOWED_EXTENSIONS = [...ALLOWED_EXTENSIONS]
export const RESUME_MAX_BYTES = MAX_RESUME_BYTES

export function getFileExtension(name: string): string {
  const n = String(name || '').trim().toLowerCase()
  const idx = n.lastIndexOf('.')
  if (idx < 0 || idx === n.length - 1) return ''
  return n.slice(idx + 1)
}

export function isAllowedResumeFile(name: string): boolean {
  const ext = getFileExtension(name)
  return (ALLOWED_EXTENSIONS as readonly string[]).includes(ext)
}

export function validateResumeFileMeta(name: string, size?: number | null): string | null {
  const ext = getFileExtension(name)
  if (!ext || !(ALLOWED_EXTENSIONS as readonly string[]).includes(ext)) {
    return '仅支持 PDF / DOCX 格式的简历'
  }
  if (typeof size === 'number' && Number.isFinite(size) && size > MAX_RESUME_BYTES) {
    return '简历文件不能超过 10MB'
  }
  if (typeof size === 'number' && Number.isFinite(size) && size <= 0) {
    return '简历文件不能为空'
  }
  return null
}

function normalizeBaseUrl(url: string): string {
  const base = (getHttpConfig().baseUrl || '').replace(/\/+$/, '')
  if (/^https?:\/\//i.test(url)) return url
  const path = url.startsWith('/') ? url : `/${url}`
  return `${base}${path}`
}

function buildUploadHeaders(): Record<string, string> {
  const headers: Record<string, string> = {
    'X-Client-Type': 'mini_program',
    'X-Trace-Id': createTraceId(),
  }
  const token = getAccessToken()
  if (token) headers['Authorization'] = `Bearer ${token}`
  return headers
}

function isAuthStatus(status: number, payload: unknown): boolean {
  if (status === 401) return true
  if (payload && typeof payload === 'object') {
    const code = (payload as any).code
    return code === 'AUTH_REQUIRED' || code === 'AUTH_TOKEN_EXPIRED' || code === 'AUTH_SESSION_REVOKED'
  }
  return false
}

async function refreshForUpload(): Promise<void> {
  const refreshToken = getRefreshToken()
  if (!refreshToken) {
    throw { code: 'AUTH_REQUIRED', message: '登录状态已失效，请重新登录', traceId: '' } satisfies HttpErrorShape
  }
  const payload = await request<Record<string, unknown>>({
    url: API_ENDPOINTS.refreshAuthSession.path,
    method: 'POST',
    data: { refreshToken, clientType: 'mini_program' },
    skipAuthRefresh: true,
    _isRetryAfterRefresh: true,
  })
  const p = payload && typeof payload === 'object' ? (payload as Record<string, unknown>) : {}
  const accessToken = typeof p.accessToken === 'string' ? p.accessToken : ''
  if (!accessToken) {
    throw { code: 'AUTH_REQUIRED', message: '登录状态已失效，请重新登录', traceId: '' } satisfies HttpErrorShape
  }
  setSession({
    accessToken,
    refreshToken: typeof p.refreshToken === 'string' ? p.refreshToken : null,
    sessionId: typeof p.sessionId === 'string' ? p.sessionId : null,
    clientType: typeof p.clientType === 'string' ? p.clientType : 'mini_program',
    userId: typeof p.userId === 'number' ? p.userId : null,
  })
}

function parseUploadPayload(data: unknown): unknown {
  if (typeof data === 'string') {
    try { return JSON.parse(data) } catch { return data }
  }
  return data
}

function doUploadOnce(input: UploadResumeInput): Promise<UploadResumeResult> {
  const url = normalizeBaseUrl('/knows/resume/upload')
  const formData: Record<string, any> = {}
  if (input.resumeName) formData.resumeName = input.resumeName
  if (input.targetCareerId != null) formData.targetCareerId = String(input.targetCareerId)
  if (input.targetJd) formData.targetJd = input.targetJd

  return new Promise<UploadResumeResult>((resolve, reject) => {
    uni.uploadFile({
      url,
      filePath: input.filePath,
      name: 'file',
      // #ifdef MP-WEIXIN
      fileName: input.fileName,
      // #endif
      formData,
      header: buildUploadHeaders(),
      success: (res: any) => {
        const status = Number(res?.statusCode || 0)
        const payload = parseUploadPayload(res?.data)
        if (status >= 200 && status < 300) {
          try {
            const unwrapped = unwrapEnvelope<any>(payload)
            const data = unwrapped?.data !== undefined && unwrapped?.resumeId === undefined ? unwrapped.data : unwrapped
            const resumeId = Number(data?.resumeId)
            const analysisId = Number(data?.analysisId)
            if (!Number.isInteger(resumeId) || resumeId <= 0 || !Number.isInteger(analysisId) || analysisId <= 0) {
              reject({ code: 'INVALID_RESPONSE', message: '上传成功但返回数据异常，请重试', traceId: '' })
              return
            }
            resolve({ resumeId, analysisId })
          } catch (e) {
            reject(e)
          }
          return
        }
        if (isAuthStatus(status, payload)) {
          reject({ code: 'AUTH_REQUIRED', message: '登录状态已失效，请重新登录', httpStatus: status, traceId: '' })
          return
        }
        if (payload && typeof payload === 'object') {
          const p = payload as any
          reject({
            code: typeof p.code === 'string' ? p.code : String(p.code ?? status),
            message: p.message || p.msg || '上传失败，请稍后重试',
            traceId: typeof p.traceId === 'string' ? p.traceId : '',
            httpStatus: status,
            data: p.data,
          })
          return
        }
        reject({ code: String(status || 'UPLOAD_ERROR'), message: '上传失败，请稍后重试', httpStatus: status, traceId: '' })
      },
      fail: (err: any) => {
        reject({ code: 'NETWORK_ERROR', message: err?.errMsg || '网络异常，请稍后重试', traceId: '' })
      },
    })
  })
}

export async function uploadResume(input: UploadResumeInput): Promise<UploadResumeResult> {
  const nameError = validateResumeFileMeta(input.fileName)
  if (nameError) throw { code: 'INVALID_FILE', message: nameError, traceId: '' }
  try {
    return await doUploadOnce(input)
  } catch (err) {
    const e = err as HttpErrorShape
    const isAuth = e?.httpStatus === 401 || e?.code === 'AUTH_REQUIRED' || e?.code === 'AUTH_TOKEN_EXPIRED'
    if (!isAuth) throw err
    try {
      await refreshForUpload()
    } catch (refreshErr) {
      clearSession()
      throw refreshErr
    }
    return await doUploadOnce(input)
  }
}

function normalizeListResponse(res: unknown): ResumeListResult {
  const r = res as any
  if (Array.isArray(r)) return { rows: r as ResumeListItem[], total: r.length }
  if (Array.isArray(r?.rows)) return { rows: r.rows, total: Number(r.total) || r.rows.length, code: r.code, msg: r.msg }
  if (Array.isArray(r?.data)) return { rows: r.data, total: Number(r.total) || r.data.length }
  return { rows: [], total: 0 }
}

export async function listResumes(params: { pageNum?: number; pageSize?: number; resumeName?: string; analysisStatus?: string } = {}): Promise<ResumeListResult> {
  const q: string[] = []
  q.push(`pageNum=${encodeURIComponent(String(params.pageNum ?? 1))}`)
  q.push(`pageSize=${encodeURIComponent(String(params.pageSize ?? 20))}`)
  if (params.resumeName) q.push(`resumeName=${encodeURIComponent(params.resumeName)}`)
  if (params.analysisStatus !== undefined && params.analysisStatus !== '') q.push(`analysisStatus=${encodeURIComponent(params.analysisStatus)}`)
  const res = await http.get<unknown>(`/knows/resume/list?${q.join('&')}`)
  return normalizeListResponse(res)
}

export async function getResumeDetail(resumeId: number | string): Promise<ResumeListItem> {
  const res = await http.get<any>(`/knows/resume/detail/${encodeURIComponent(String(resumeId))}`)
  // AjaxResult unwrap gives data directly in our http; but be defensive
  if (res && typeof res === 'object' && 'resumeId' in res) return res as ResumeListItem
  if (res?.data && typeof res.data === 'object') return res.data as ResumeListItem
  return (res || {}) as ResumeListItem
}

export async function getResumeAnalysis(analysisId: number | string): Promise<ResumeAnalysis> {
  const res = await http.get<any>(`/knows/resume/analysis/${encodeURIComponent(String(analysisId))}`)
  if (res && typeof res === 'object' && ('status' in res || 'analysisId' in res)) return res as ResumeAnalysis
  if (res?.data && typeof res.data === 'object') return res.data as ResumeAnalysis
  return (res || {}) as ResumeAnalysis
}

export async function retryResumeAnalysis(analysisId: number | string): Promise<void> {
  await http.post(`/knows/resume/analysis/${encodeURIComponent(String(analysisId))}/retry`, {})
}

export async function reanalyzeResume(resumeId: number | string, body: { targetCareerId?: number | null; targetJd?: string } = {}): Promise<{ resumeId: number; analysisId: number }> {
  const res = await http.post<any>(`/knows/resume/analyze/${encodeURIComponent(String(resumeId))}`, body)
  const data = res?.data && res?.analysisId === undefined ? res.data : res
  return { resumeId: Number(data?.resumeId ?? resumeId), analysisId: Number(data?.analysisId) }
}

export async function deleteResume(resumeId: number | string): Promise<void> {
  await http.del(`/knows/resume/${encodeURIComponent(String(resumeId))}`)
}
