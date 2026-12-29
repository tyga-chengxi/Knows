/**
 * Mini-program auth session state (M4 S1).
 * - accessToken: memory only (lost on process restart, which is fine).
 * - refreshToken: persisted in mini-program storage with fixed prefix.
 * - No Web Cookie/CSRF, no admin session.
 */

export const STORAGE_KEYS = {
  refreshToken: 'knows_mp_refresh_token',
  sessionId: 'knows_mp_session_id',
  clientType: 'knows_mp_client_type',
  userId: 'knows_mp_user_id'
} as const

export interface AuthSessionSnapshot {
  accessToken: string | null
  refreshToken: string | null
  sessionId: string | null
  clientType: string | null
  userId: number | null
}

type Listener = (snapshot: AuthSessionSnapshot) => void

let accessToken: string | null = null
let refreshToken: string | null = null
let sessionId: string | null = null
let clientType: string | null = null
let userId: number | null = null
const listeners = new Set<Listener>()

function hasUniStorage(): boolean {
  return typeof uni !== 'undefined'
    && typeof uni.getStorageSync === 'function'
    && typeof uni.setStorageSync === 'function'
    && typeof uni.removeStorageSync === 'function'
}

function readStorage(key: string): string | null {
  if (!hasUniStorage()) return null
  try {
    const v = uni.getStorageSync(key)
    if (v === null || v === undefined || v === '') return null
    return String(v)
  } catch {
    return null
  }
}

function writeStorage(key: string, value: string | null | undefined): void {
  if (!hasUniStorage()) return
  try {
    if (value === null || value === undefined || value === '') {
      uni.removeStorageSync(key)
    } else {
      uni.setStorageSync(key, value)
    }
  } catch {
    // Storage failures should not crash auth flow; memory state remains source of truth for access token.
  }
}

function notify(): void {
  const snap = getSessionSnapshot()
  listeners.forEach((fn) => {
    try { fn(snap) } catch { /* listener errors must not break session updates */ }
  })
}

export function getSessionSnapshot(): AuthSessionSnapshot {
  return { accessToken, refreshToken, sessionId, clientType, userId }
}

export function getAccessToken(): string | null {
  return accessToken
}

export function getRefreshToken(): string | null {
  return refreshToken
}

export function getSessionId(): string | null {
  return sessionId
}

export function isLoggedIn(): boolean {
  return !!accessToken
}

/** True when we can attempt a silent refresh (refresh token present). */
export function hasRefreshCredential(): boolean {
  return !!refreshToken
}

export function subscribeSession(listener: Listener): () => void {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

/**
 * Hydrate refresh token (and metadata) from storage into memory.
 * Access token is intentionally NOT persisted.
 */
export function hydrateSessionFromStorage(): AuthSessionSnapshot {
  refreshToken = readStorage(STORAGE_KEYS.refreshToken)
  sessionId = readStorage(STORAGE_KEYS.sessionId)
  clientType = readStorage(STORAGE_KEYS.clientType)
  const rawUserId = readStorage(STORAGE_KEYS.userId)
  const parsed = rawUserId ? Number(rawUserId) : NaN
  userId = Number.isFinite(parsed) && parsed > 0 ? parsed : null
  // accessToken stays null after hydration; caller should refresh if needed.
  notify()
  return getSessionSnapshot()
}

export interface SessionTokensInput {
  accessToken: string
  refreshToken?: string | null
  sessionId?: string | null
  clientType?: string | null
  userId?: number | null
}

export function setSession(input: SessionTokensInput): AuthSessionSnapshot {
  accessToken = input.accessToken || null
  if (input.refreshToken !== undefined) {
    refreshToken = input.refreshToken || null
    writeStorage(STORAGE_KEYS.refreshToken, refreshToken)
  }
  if (input.sessionId !== undefined) {
    sessionId = input.sessionId || null
    writeStorage(STORAGE_KEYS.sessionId, sessionId)
  }
  if (input.clientType !== undefined) {
    clientType = input.clientType || null
    writeStorage(STORAGE_KEYS.clientType, clientType)
  }
  if (input.userId !== undefined) {
    userId = typeof input.userId === 'number' && Number.isFinite(input.userId) ? input.userId : null
    writeStorage(STORAGE_KEYS.userId, userId === null ? null : String(userId))
  }
  notify()
  return getSessionSnapshot()
}

export function clearSession(): AuthSessionSnapshot {
  accessToken = null
  refreshToken = null
  sessionId = null
  clientType = null
  userId = null
  writeStorage(STORAGE_KEYS.refreshToken, null)
  writeStorage(STORAGE_KEYS.sessionId, null)
  writeStorage(STORAGE_KEYS.clientType, null)
  writeStorage(STORAGE_KEYS.userId, null)
  notify()
  return getSessionSnapshot()
}

/** Test-only helper to reset in-memory state without touching real storage. */
export function resetSessionMemoryForTest(): void {
  accessToken = null
  refreshToken = null
  sessionId = null
  clientType = null
  userId = null
  listeners.clear()
}
