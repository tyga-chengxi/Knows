const BLOCKED_REDIRECT_PATHS = new Set(['/login', '/register', '/401', '/404', '/lock'])
const CONTROL_CHAR_RE = /[\u0000-\u001F\u007F]/

function extractPathname(target) {
  const idx = target.search(/[?#]/)
  return idx === -1 ? target : target.slice(0, idx)
}

/**
 * 校验登录回跳地址，拦截外链、协议相对路径、控制字符与登录/错误页循环。
 */
export function normalizeSafeRedirect(raw, fallback = '/') {
  const candidate = Array.isArray(raw) ? raw[0] : raw
  if (typeof candidate !== 'string') return fallback

  let decoded = candidate.trim()
  if (!decoded) return fallback
  try {
    decoded = decodeURIComponent(decoded).trim()
  } catch {
    return fallback
  }

  if (!decoded.startsWith('/') || decoded.startsWith('//') || decoded.includes('\\')) {
    return fallback
  }
  if (CONTROL_CHAR_RE.test(decoded)) {
    return fallback
  }

  const pathname = extractPathname(decoded)
  if (!pathname || BLOCKED_REDIRECT_PATHS.has(pathname)) {
    return fallback
  }
  return decoded
}

/**
 * 构造未登录跳转链接，对完整深链编码以防多参数被拆散。
 */
export function buildLoginRedirect(fullPath) {
  const safe = normalizeSafeRedirect(fullPath, '')
  if (!safe || safe === '/') {
    return '/login'
  }
  return `/login?redirect=${encodeURIComponent(safe)}`
}

/**
 * 合并登录页额外查询参数并输出安全跳转目标，避免 path 内已含 query 时被截断。
 */
export function buildPostLoginTarget(rawRedirect, extraQuery = {}, fallback = '/') {
  const safe = normalizeSafeRedirect(rawRedirect, fallback)
  const extraEntries = Object.entries(extraQuery || {}).filter(
    ([key, val]) => key !== 'redirect' && val !== undefined && val !== null && val !== ''
  )
  if (extraEntries.length === 0) {
    return safe
  }

  const hashIdx = safe.indexOf('#')
  const beforeHash = hashIdx === -1 ? safe : safe.slice(0, hashIdx)
  const hash = hashIdx === -1 ? '' : safe.slice(hashIdx)
  const queryIdx = beforeHash.indexOf('?')
  const pathname = queryIdx === -1 ? beforeHash : beforeHash.slice(0, queryIdx)
  const params = new URLSearchParams(queryIdx === -1 ? '' : beforeHash.slice(queryIdx + 1))

  for (const [key, val] of extraEntries) {
    if (!params.has(key)) {
      params.set(key, Array.isArray(val) ? String(val[0]) : String(val))
    }
  }
  const serialized = params.toString()
  return `${pathname}${serialized ? `?${serialized}` : ''}${hash}`
}

/**
 * 校验目标路径在当前已注册路由中是否可达（未落入 404 通配与受限页），不可达则回退首页。
 */
export function resolveAuthorizedTarget(target, router, fallback = '/') {
  const safe = normalizeSafeRedirect(target, fallback)
  if (!router || typeof router.resolve !== 'function') {
    return safe
  }

  let resolved
  try {
    resolved = router.resolve(safe)
  } catch {
    return fallback
  }

  const matched = Array.isArray(resolved?.matched) ? resolved.matched : []
  if (matched.length === 0) {
    return fallback
  }

  const hitsCatchAll = matched.some(
    (record) => record?.path === '/:pathMatch(.*)*' || record?.name === 'NotFound'
  )
  if (hitsCatchAll) {
    return fallback
  }

  const resolvedPath = extractPathname(resolved.path || safe)
  if (BLOCKED_REDIRECT_PATHS.has(resolvedPath)) {
    return fallback
  }
  return safe
}
