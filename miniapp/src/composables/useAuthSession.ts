import { computed, ref } from 'vue'
import {
  clearSession,
  getAccessToken,
  getRefreshToken,
  getSessionSnapshot,
  hydrateSessionFromStorage,
  isLoggedIn,
  setSession,
  subscribeSession,
  type AuthSessionSnapshot
} from '../stores/session'
import {
  loginBySms,
  loginByWeChat,
  logout as logoutService,
  refreshSession as refreshSessionService,
  sendSmsCode
} from '../services/auth'
import { mapApiError, type KnowsErrorView } from '../utils/error-map'

const snapshot = ref<AuthSessionSnapshot>(getSessionSnapshot())
const bootstrapped = ref(false)
const authLoading = ref(false)
const lastError = ref<KnowsErrorView | null>(null)

let subscribed = false
function ensureSubscribed(): void {
  if (subscribed) return
  subscribeSession((next) => {
    snapshot.value = next
  })
  subscribed = true
}

export function useAuthSession() {
  ensureSubscribed()

  const loggedIn = computed(() => !!snapshot.value.accessToken)
  const hasRefreshToken = computed(() => !!snapshot.value.refreshToken)

  function syncSnapshot(): AuthSessionSnapshot {
    snapshot.value = getSessionSnapshot()
    return snapshot.value
  }

  async function bootstrap(): Promise<AuthSessionSnapshot> {
    if (bootstrapped.value) return snapshot.value
    hydrateSessionFromStorage()
    syncSnapshot()
    // If we have a refresh token but no access token, try silent refresh.
    if (!getAccessToken() && getRefreshToken()) {
      try {
        await refreshSessionService()
      } catch {
        // refreshSessionService failure handling is owned by caller/http; keep state as hydrated.
        // If refresh failed due to expired/revoked token, http/auth flow may have cleared session.
        syncSnapshot()
      }
    }
    bootstrapped.value = true
    return snapshot.value
  }

  async function requestSmsCode(phone: string): Promise<void> {
    authLoading.value = true
    lastError.value = null
    try {
      await sendSmsCode(phone, 'login')
    } catch (e) {
      lastError.value = mapApiError(e)
      throw e
    } finally {
      authLoading.value = false
    }
  }

  async function loginWithSms(phone: string, code: string): Promise<AuthSessionSnapshot> {
    authLoading.value = true
    lastError.value = null
    try {
      const next = await loginBySms(phone, code)
      snapshot.value = next
      return next
    } catch (e) {
      lastError.value = mapApiError(e)
      throw e
    } finally {
      authLoading.value = false
    }
  }

  async function loginWithWeChat(): Promise<{ bindRequired: boolean; pendingOpenId?: string }> {
    authLoading.value = true
    lastError.value = null
    try {
      const res = await loginByWeChat()
      syncSnapshot()
      return { bindRequired: res.bindRequired, pendingOpenId: res.pendingOpenId }
    } catch (e) {
      lastError.value = mapApiError(e)
      throw e
    } finally {
      authLoading.value = false
    }
  }

  async function logout(): Promise<void> {
    authLoading.value = true
    lastError.value = null
    try {
      await logoutService()
    } finally {
      syncSnapshot()
      authLoading.value = false
    }
  }

  function markLoggedOut(): void {
    clearSession()
    syncSnapshot()
  }

  return {
    snapshot,
    loggedIn,
    hasRefreshToken,
    bootstrapped,
    authLoading,
    lastError,
    bootstrap,
    requestSmsCode,
    loginWithSms,
    loginWithWeChat,
    logout,
    markLoggedOut,
    refreshSession: async () => {
      const next = await refreshSessionService()
      snapshot.value = next
      return next
    },
    setSession,
    isLoggedIn,
    syncSnapshot
  }
}
