// AUTO-GENERATED from contracts/generated/openapi.yaml by scripts/generate-contracts.mjs. DO NOT EDIT.
export declare const API_ENDPOINTS: {
  readonly bindPhone: { readonly method: 'POST'; readonly path: '/knows/auth/phone/bind' };
  readonly cancelChatTurn: { readonly method: 'POST'; readonly path: '/knows/turns/{turnId}/cancel' };
  readonly checkRagEvalGate: { readonly method: 'POST'; readonly path: '/knows/rag/eval/gate' };
  readonly getAiUsageSummary: { readonly method: 'GET'; readonly path: '/knows/ai/usage/summary' };
  readonly getChatTurnSnapshot: { readonly method: 'GET'; readonly path: '/knows/turns/{turnId}' };
  readonly listAuthSessions: { readonly method: 'GET'; readonly path: '/knows/auth/sessions' };
  readonly listKnowledgeDocuments: { readonly method: 'GET'; readonly path: '/knows/knowledge/documents' };
  readonly loginByPassword: { readonly method: 'POST'; readonly path: '/knows/auth/login/password' };
  readonly loginByPhoneCode: { readonly method: 'POST'; readonly path: '/knows/auth/login/phone' };
  readonly loginByWeChatCode: { readonly method: 'POST'; readonly path: '/knows/auth/wx/login' };
  readonly logoutSession: { readonly method: 'POST'; readonly path: '/knows/auth/logout' };
  readonly reconcileRagIndex: { readonly method: 'POST'; readonly path: '/knows/knowledge/reconcile' };
  readonly refreshAuthSession: { readonly method: 'POST'; readonly path: '/knows/auth/refresh' };
  readonly retryKnowledgeDocument: { readonly method: 'POST'; readonly path: '/knows/knowledge/documents/{docId}/retry' };
  readonly revokeAllAuthSessions: { readonly method: 'POST'; readonly path: '/knows/auth/sessions/revoke-all' };
  readonly revokeSingleAuthSession: { readonly method: 'DELETE'; readonly path: '/knows/auth/sessions/{sessionId}' };
  readonly runRagEval: { readonly method: 'POST'; readonly path: '/knows/rag/eval' };
  readonly sendSmsCode: { readonly method: 'POST'; readonly path: '/knows/auth/sms/send' };
  readonly streamOrPollTurnEvents: { readonly method: 'GET'; readonly path: '/knows/turns/{turnId}/events' };
  readonly submitChatTurn: { readonly method: 'POST'; readonly path: '/knows/sessions/{sessionId}/turns' };
};

export declare function buildApiPath(
  template: string,
  params?: Record<string, string | number>
): string;
