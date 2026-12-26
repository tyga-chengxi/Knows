// AUTO-GENERATED from contracts/errors.yaml by scripts/generate-contracts.mjs. DO NOT EDIT.
export declare const ERROR_CATALOG_VERSION: number;

export type KnowsErrorCode =
  | 'VALIDATION_FAILED'
  | 'AUTH_REQUIRED'
  | 'AUTH_TOKEN_EXPIRED'
  | 'AUTH_SESSION_REVOKED'
  | 'AUTH_REFRESH_REPLAY'
  | 'AUTH_AUDIENCE_MISMATCH'
  | 'AUTH_SMS_RATE_LIMITED'
  | 'AUTH_SMS_CODE_INVALID'
  | 'AUTH_PHONE_CONFLICT'
  | 'AUTH_EXTERNAL_BOUND'
  | 'PERM_DENIED'
  | 'RESOURCE_NOT_FOUND'
  | 'RATE_LIMITED'
  | 'QUOTA_EXCEEDED'
  | 'TURN_CONFLICT'
  | 'TURN_CANCELLED'
  | 'AI_BUDGET_EXCEEDED'
  | 'AI_CONCURRENCY_LIMITED'
  | 'AI_UPSTREAM_TIMEOUT'
  | 'AI_UPSTREAM_UNAVAILABLE'
  | 'AI_UPSTREAM_ERROR'
  | 'AI_MID_STREAM_FAILED'
  | 'RAG_DEGRADED'
  | 'INTERNAL_ERROR';

export interface KnowsErrorMeta {
  readonly code: KnowsErrorCode;
  readonly httpStatus: number;
  readonly category: string;
  readonly retryable: boolean;
  readonly alert: boolean;
  readonly userMessage: string;
}

export declare const ERROR_CODES: {
  readonly VALIDATION_FAILED: 'VALIDATION_FAILED';
  readonly AUTH_REQUIRED: 'AUTH_REQUIRED';
  readonly AUTH_TOKEN_EXPIRED: 'AUTH_TOKEN_EXPIRED';
  readonly AUTH_SESSION_REVOKED: 'AUTH_SESSION_REVOKED';
  readonly AUTH_REFRESH_REPLAY: 'AUTH_REFRESH_REPLAY';
  readonly AUTH_AUDIENCE_MISMATCH: 'AUTH_AUDIENCE_MISMATCH';
  readonly AUTH_SMS_RATE_LIMITED: 'AUTH_SMS_RATE_LIMITED';
  readonly AUTH_SMS_CODE_INVALID: 'AUTH_SMS_CODE_INVALID';
  readonly AUTH_PHONE_CONFLICT: 'AUTH_PHONE_CONFLICT';
  readonly AUTH_EXTERNAL_BOUND: 'AUTH_EXTERNAL_BOUND';
  readonly PERM_DENIED: 'PERM_DENIED';
  readonly RESOURCE_NOT_FOUND: 'RESOURCE_NOT_FOUND';
  readonly RATE_LIMITED: 'RATE_LIMITED';
  readonly QUOTA_EXCEEDED: 'QUOTA_EXCEEDED';
  readonly TURN_CONFLICT: 'TURN_CONFLICT';
  readonly TURN_CANCELLED: 'TURN_CANCELLED';
  readonly AI_BUDGET_EXCEEDED: 'AI_BUDGET_EXCEEDED';
  readonly AI_CONCURRENCY_LIMITED: 'AI_CONCURRENCY_LIMITED';
  readonly AI_UPSTREAM_TIMEOUT: 'AI_UPSTREAM_TIMEOUT';
  readonly AI_UPSTREAM_UNAVAILABLE: 'AI_UPSTREAM_UNAVAILABLE';
  readonly AI_UPSTREAM_ERROR: 'AI_UPSTREAM_ERROR';
  readonly AI_MID_STREAM_FAILED: 'AI_MID_STREAM_FAILED';
  readonly RAG_DEGRADED: 'RAG_DEGRADED';
  readonly INTERNAL_ERROR: 'INTERNAL_ERROR';
};

export declare const ERROR_CATALOG: Readonly<Record<KnowsErrorCode, KnowsErrorMeta>>;

export declare function getErrorMeta(code?: string | null): KnowsErrorMeta;
export declare function getErrorMessage(code?: string | null, fallbackMessage?: string): string;
