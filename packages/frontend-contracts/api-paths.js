// AUTO-GENERATED from contracts/generated/openapi.yaml by scripts/generate-contracts.mjs. DO NOT EDIT.
export const API_ENDPOINTS = Object.freeze({
  bindPhone: Object.freeze({ method: 'POST', path: '/knows/auth/phone/bind' }),
  cancelChatTurn: Object.freeze({ method: 'POST', path: '/knows/turns/{turnId}/cancel' }),
  checkRagEvalGate: Object.freeze({ method: 'POST', path: '/knows/rag/eval/gate' }),
  getAiUsageSummary: Object.freeze({ method: 'GET', path: '/knows/ai/usage/summary' }),
  getChatTurnSnapshot: Object.freeze({ method: 'GET', path: '/knows/turns/{turnId}' }),
  listAuthSessions: Object.freeze({ method: 'GET', path: '/knows/auth/sessions' }),
  listKnowledgeDocuments: Object.freeze({ method: 'GET', path: '/knows/knowledge/documents' }),
  loginByPassword: Object.freeze({ method: 'POST', path: '/knows/auth/login/password' }),
  loginByPhoneCode: Object.freeze({ method: 'POST', path: '/knows/auth/login/phone' }),
  loginByWeChatCode: Object.freeze({ method: 'POST', path: '/knows/auth/wx/login' }),
  logoutSession: Object.freeze({ method: 'POST', path: '/knows/auth/logout' }),
  reconcileRagIndex: Object.freeze({ method: 'POST', path: '/knows/knowledge/reconcile' }),
  refreshAuthSession: Object.freeze({ method: 'POST', path: '/knows/auth/refresh' }),
  retryKnowledgeDocument: Object.freeze({ method: 'POST', path: '/knows/knowledge/documents/{docId}/retry' }),
  revokeAllAuthSessions: Object.freeze({ method: 'POST', path: '/knows/auth/sessions/revoke-all' }),
  revokeSingleAuthSession: Object.freeze({ method: 'DELETE', path: '/knows/auth/sessions/{sessionId}' }),
  runRagEval: Object.freeze({ method: 'POST', path: '/knows/rag/eval' }),
  sendSmsCode: Object.freeze({ method: 'POST', path: '/knows/auth/sms/send' }),
  streamOrPollTurnEvents: Object.freeze({ method: 'GET', path: '/knows/turns/{turnId}/events' }),
  submitChatTurn: Object.freeze({ method: 'POST', path: '/knows/sessions/{sessionId}/turns' }),
})

export function buildApiPath(template, params = {}) {
  return String(template).replace(/\{([a-zA-Z0-9_]+)\}/g, (_, key) => {
    if (params[key] === undefined || params[key] === null) {
      throw new Error(`Missing path parameter: ${key}`)
    }
    return encodeURIComponent(String(params[key]))
  })
}
