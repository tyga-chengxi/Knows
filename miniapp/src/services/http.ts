/**
 * HTTP skeleton for Knows miniapp (M4 Step 0).
 * - Injects X-Client-Type: mini_program and X-Trace-Id on every request.
 * - Unwraps common backend envelopes (AjaxResult {code,msg,data} and direct data).
 * - Does NOT contain business logic; auth refresh/retry is added in S1.
 */

export type HttpMethod = 'GET' | 'POST' | 'PUT' | 'DELETE'

export interface RequestOptions<TBody = unknown> {
  url: string
  method?: HttpMethod
  data?: TBody
  header?: Record<string, string>
  timeout?: number
  /** When true, return raw response payload without envelope unwrapping. */
  raw?: boolean
}

export interface HttpErrorShape {
  code: string
  message: string
  traceId: string
  httpStatus?: number
  data?: unknown
}

export interface HttpClientConfig {
  baseUrl: string
  getAccessToken?: () => string | null | undefined
}

const DEFAULT_TIMEOUT = 15000

let clientConfig: HttpClientConfig = {
  baseUrl: ''
}

export function configureHttp(config: Partial<HttpClientConfig>): void {
  clientConfig = { ...clientConfig, ...config }
}

export function getHttpConfig(): HttpClientConfig {
  return { ...clientConfig }
}

export function createTraceId(): string {
  // Small unique-ish trace id for request correlation; server may override/echo.
  const ts = Date.now().toString(36)
  const rand = Math.random().toString(36).slice(2, 10)
  return `mp-${ts}-${rand}`
}

function joinUrl(baseUrl: string, url: string): string {
  if (/^https?:\/\//i.test(url)) return url
  const base = (baseUrl || '').replace(/\/+$/, '')
  const path = url.startsWith('/') ? url : `/${url}`
  return `${base}${path}`
}

function isPlainObject(v: unknown): v is Record<string, unknown> {
  return v !== null && typeof v === 'object' && !Array.isArray(v)
}

/**
 * Unwrap backend response envelope.
 * Supports:
 * - AjaxResult: { code: number, msg: string, data: any }
 * - Direct error envelope: { code: string, message: string, traceId?: string }
 * - Raw payload (returned as-is)
 */
export function unwrapEnvelope<T>(payload: unknown): T {
  if (!isPlainObject(payload)) return payload as T

  // AjaxResult numeric code shape
  if (typeof payload.code === 'number') {
    const code = payload.code
    const msg = typeof payload.msg === 'string' ? payload.msg : (typeof payload.message === 'string' ? payload.message : '')
    if (code === 200 || code === 0) {
      return (payload.data !== undefined ? payload.data : payload) as T
    }
    const err: HttpErrorShape = {
      code: String(code),
      message: msg || '请求失败，请稍后重试',
      traceId: typeof payload.traceId === 'string' ? payload.traceId : '',
      httpStatus: code,
      data: payload.data
    }
    throw err
  }

  // String-code error envelope (contracts/ApiErrorResponse)
  if (typeof payload.code === 'string' && payload.code.trim()) {
    // Heuristic: if it looks like an error (has message and no accessToken/data success marker) treat as error only
    // when paired with non-2xx semantic usage by caller. Here we only throw for obvious error envelopes.
    // Callers may pass raw=true for auth endpoints that return code strings.
    const hasErrorShape = typeof payload.message === 'string' && ('traceId' in payload || !('accessToken' in payload))
    if (hasErrorShape && !('accessToken' in payload) && !('turnId' in payload) && !('events' in payload) && !('data' in payload)) {
      const err: HttpErrorShape = {
        code: payload.code,
        message: (payload.message as string) || '请求失败，请稍后重试',
        traceId: typeof payload.traceId === 'string' ? payload.traceId : '',
        data: payload.data
      }
      throw err
    }
  }

  return payload as T
}

export function buildHeaders(extra?: Record<string, string>): Record<string, string> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    'X-Client-Type': 'mini_program',
    'X-Trace-Id': createTraceId(),
    ...(extra || {})
  }
  const token = clientConfig.getAccessToken?.()
  if (token) headers['Authorization'] = `Bearer ${token}`
  return headers
}

export async function request<T = unknown>(options: RequestOptions): Promise<T> {
  const url = joinUrl(clientConfig.baseUrl, options.url)
  const header = buildHeaders(options.header)

  return new Promise<T>((resolve, reject) => {
    uni.request({
      url,
      method: (options.method || 'GET') as any,
      data: options.data as any,
      header,
      timeout: options.timeout ?? DEFAULT_TIMEOUT,
      success: (res: any) => {
        const status = Number(res?.statusCode || 0)
        const payload = res?.data
        if (status >= 200 && status < 300) {
          try {
            resolve(options.raw ? (payload as T) : unwrapEnvelope<T>(payload))
          } catch (e) {
            reject(e)
          }
          return
        }
        if (isPlainObject(payload)) {
          const err: HttpErrorShape = {
            code: typeof payload.code === 'string' ? payload.code : String(payload.code ?? status),
            message: typeof payload.message === 'string' ? payload.message : (typeof payload.msg === 'string' ? payload.msg : '请求失败，请稍后重试'),
            traceId: typeof payload.traceId === 'string' ? payload.traceId : (header['X-Trace-Id'] || ''),
            httpStatus: status,
            data: payload.data
          }
          reject(err)
          return
        }
        reject({
          code: String(status || 'HTTP_ERROR'),
          message: '请求失败，请稍后重试',
          traceId: header['X-Trace-Id'] || '',
          httpStatus: status,
          data: payload
        } as HttpErrorShape)
      },
      fail: (err: any) => {
        reject({
          code: 'NETWORK_ERROR',
          message: typeof err?.errMsg === 'string' ? err.errMsg : '网络异常，请稍后重试',
          traceId: header['X-Trace-Id'] || '',
          data: err
        } as HttpErrorShape)
      }
    })
  })
}

export const http = {
  get: <T = unknown>(url: string, data?: unknown, header?: Record<string, string>) =>
    request<T>({ url, method: 'GET', data, header }),
  post: <T = unknown>(url: string, data?: unknown, header?: Record<string, string>) =>
    request<T>({ url, method: 'POST', data, header }),
  put: <T = unknown>(url: string, data?: unknown, header?: Record<string, string>) =>
    request<T>({ url, method: 'PUT', data, header }),
  del: <T = unknown>(url: string, data?: unknown, header?: Record<string, string>) =>
    request<T>({ url, method: 'DELETE', data, header })
}
