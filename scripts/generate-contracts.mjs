import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const CODE_RE = /^[A-Z][A-Z0-9_]+$/;
const HTTP_METHODS = new Set(['get', 'post', 'put', 'delete', 'patch']);

function normalizeLf(text) {
  return String(text).replace(/\r\n/g, '\n');
}

function unquoteYamlString(raw) {
  const s = raw.trim();
  if ((s.startsWith('"') && s.endsWith('"')) || (s.startsWith("'") && s.endsWith("'"))) {
    return s.slice(1, -1).replace(/\\"/g, '"').replace(/\\\\/g, '\\');
  }
  return s;
}

/** 轻量零依赖解析 contracts/errors.yaml（固定列表 schema） */
export function parseErrorsYaml(content) {
  const lines = normalizeLf(content).split('\n');
  let version = 1;
  const errors = [];
  let current = null;

  for (let i = 0; i < lines.length; i++) {
    const rawLine = lines[i];
    const trimmed = rawLine.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;

    if (trimmed.startsWith('version:')) {
      version = Number.parseInt(trimmed.slice('version:'.length).trim(), 10);
      continue;
    }
    if (trimmed === 'errors:') continue;

    if (trimmed.startsWith('- ')) {
      if (current) errors.push(current);
      current = {};
      const rest = trimmed.slice(2).trim();
      const colonIdx = rest.indexOf(':');
      if (colonIdx > 0) {
        const k = rest.slice(0, colonIdx).trim();
        const v = rest.slice(colonIdx + 1).trim();
        assignErrorField(current, k, v);
      }
      continue;
    }

    if (current) {
      const colonIdx = trimmed.indexOf(':');
      if (colonIdx > 0) {
        const k = trimmed.slice(0, colonIdx).trim();
        const v = trimmed.slice(colonIdx + 1).trim();
        assignErrorField(current, k, v);
      }
    }
  }
  if (current) errors.push(current);

  const seen = new Set();
  for (const err of errors) {
    if (!err.code || !CODE_RE.test(err.code)) {
      throw new Error(`errors.yaml 包含非法错误码: '${err.code || ''}'`);
    }
    if (seen.has(err.code)) {
      throw new Error(`errors.yaml 包含重复错误码: '${err.code}'`);
    }
    seen.add(err.code);
    if (!Number.isInteger(err.httpStatus) || err.httpStatus < 200 || err.httpStatus > 599) {
      throw new Error(`错误码 ${err.code} 的 httpStatus 非法: ${err.httpStatus}`);
    }
    if (!err.userMessage || !String(err.userMessage).trim()) {
      throw new Error(`错误码 ${err.code} 缺少非空 userMessage`);
    }
  }
  return { version, errors };
}

function assignErrorField(obj, key, rawVal) {
  if (key === 'httpStatus') {
    obj.httpStatus = Number.parseInt(rawVal, 10);
  } else if (key === 'retryable' || key === 'alert') {
    obj[key] = rawVal === 'true';
  } else {
    obj[key] = unquoteYamlString(rawVal);
  }
}

/** 解析 contracts/generated/openapi.yaml 中的 paths / methods / operationId */
export function parseOpenApiPaths(content) {
  const lines = normalizeLf(content).split('\n');
  const endpoints = [];
  let inPaths = false;
  let currentPath = null;
  let currentMethod = null;
  let currentOpId = null;

  const flush = () => {
    if (currentPath && currentMethod && currentOpId) {
      endpoints.push({
        operationId: currentOpId,
        method: currentMethod.toUpperCase(),
        path: currentPath,
      });
    }
    currentOpId = null;
  };

  for (const rawLine of lines) {
    const trimmed = rawLine.trim();
    if (!trimmed || trimmed.startsWith('#')) continue;
    const indent = rawLine.length - rawLine.trimStart().length;

    if (indent === 0) {
      flush();
      inPaths = trimmed === 'paths:';
      currentPath = null;
      currentMethod = null;
      continue;
    }
    if (!inPaths) continue;

    if (indent === 2 && trimmed.startsWith('/') && trimmed.endsWith(':')) {
      flush();
      currentPath = trimmed.slice(0, -1);
      currentMethod = null;
      continue;
    }
    if (indent === 4 && trimmed.endsWith(':')) {
      const m = trimmed.slice(0, -1).toLowerCase();
      if (HTTP_METHODS.has(m)) {
        flush();
        currentMethod = m;
      }
      continue;
    }
    if (indent === 6 && trimmed.startsWith('operationId:')) {
      currentOpId = unquoteYamlString(trimmed.slice('operationId:'.length));
    }
  }
  flush();

  endpoints.sort((a, b) => a.operationId.localeCompare(b.operationId));
  return endpoints;
}

function javaEscape(str) {
  return String(str).replace(/\\/g, '\\\\').replace(/"/g, '\\"');
}

function renderJavaErrorCode({ version, errors }) {
  const entries = errors
    .map(
      (e) =>
        `    ${e.code}("${e.code}", ${e.httpStatus}, "${javaEscape(e.category || 'system')}", ${Boolean(
          e.retryable
        )}, ${Boolean(e.alert)}, "${javaEscape(e.userMessage)}")`
    )
    .join(',\n');

  return `package com.ruoyi.knows.contract;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Knows 统一错误码枚举（由 scripts/generate-contracts.mjs 从 contracts/errors.yaml 自动生成，严禁手改）。
 *
 * <p>目录版本：v${version}</p>
 */
public enum KnowsErrorCode {

${entries};

    private static final Map<String, KnowsErrorCode> BY_CODE;

    static {
        Map<String, KnowsErrorCode> map = new LinkedHashMap<>();
        for (KnowsErrorCode item : values()) {
            map.put(item.code, item);
        }
        BY_CODE = Collections.unmodifiableMap(map);
    }

    private final String code;
    private final int httpStatus;
    private final String category;
    private final boolean retryable;
    private final boolean alert;
    private final String userMessage;

    KnowsErrorCode(String code, int httpStatus, String category,
                   boolean retryable, boolean alert, String userMessage) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.category = category;
        this.retryable = retryable;
        this.alert = alert;
        this.userMessage = userMessage;
    }

    public String code() {
        return code;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String category() {
        return category;
    }

    public boolean retryable() {
        return retryable;
    }

    public boolean alert() {
        return alert;
    }

    public String userMessage() {
        return userMessage;
    }

    public static KnowsErrorCode fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return INTERNAL_ERROR;
        }
        return BY_CODE.getOrDefault(raw.trim(), INTERNAL_ERROR);
    }

    public static boolean isRegistered(String raw) {
        return raw != null && BY_CODE.containsKey(raw.trim());
    }
}
`;
}

function renderErrorsJs({ version, errors }) {
  const codeLines = errors.map((e) => `  ${e.code}: '${e.code}',`).join('\n');
  const catalogLines = errors
    .map(
      (e) =>
        `  ${e.code}: Object.freeze({ code: '${e.code}', httpStatus: ${e.httpStatus}, category: '${
          e.category || 'system'
        }', retryable: ${Boolean(e.retryable)}, alert: ${Boolean(e.alert)}, userMessage: ${JSON.stringify(
          e.userMessage
        )} }),`
    )
    .join('\n');

  return `// AUTO-GENERATED from contracts/errors.yaml by scripts/generate-contracts.mjs. DO NOT EDIT.
export const ERROR_CATALOG_VERSION = ${version}

export const ERROR_CODES = Object.freeze({
${codeLines}
})

export const ERROR_CATALOG = Object.freeze({
${catalogLines}
})

export function getErrorMeta(code) {
  if (typeof code === 'string' && Object.prototype.hasOwnProperty.call(ERROR_CATALOG, code)) {
    return ERROR_CATALOG[code]
  }
  return ERROR_CATALOG.INTERNAL_ERROR
}

export function getErrorMessage(code, fallbackMessage) {
  if (typeof code === 'string' && Object.prototype.hasOwnProperty.call(ERROR_CATALOG, code)) {
    return ERROR_CATALOG[code].userMessage
  }
  return fallbackMessage || ERROR_CATALOG.INTERNAL_ERROR.userMessage
}
`;
}

function renderErrorsDts({ errors }) {
  const union = errors.map((e) => `  | '${e.code}'`).join('\n');
  const props = errors.map((e) => `  readonly ${e.code}: '${e.code}';`).join('\n');
  return `// AUTO-GENERATED from contracts/errors.yaml by scripts/generate-contracts.mjs. DO NOT EDIT.
export declare const ERROR_CATALOG_VERSION: number;

export type KnowsErrorCode =
${union};

export interface KnowsErrorMeta {
  readonly code: KnowsErrorCode;
  readonly httpStatus: number;
  readonly category: string;
  readonly retryable: boolean;
  readonly alert: boolean;
  readonly userMessage: string;
}

export declare const ERROR_CODES: {
${props}
};

export declare const ERROR_CATALOG: Readonly<Record<KnowsErrorCode, KnowsErrorMeta>>;

export declare function getErrorMeta(code?: string | null): KnowsErrorMeta;
export declare function getErrorMessage(code?: string | null, fallbackMessage?: string): string;
`;
}

function renderEventsJs(eventSchema) {
  const eventLines = eventSchema.events
    .map((e) => `  ${e.enumName}: '${e.eventName}',`)
    .join('\n');
  const terminalList = eventSchema.events
    .filter((e) => e.terminal)
    .map((e) => `'${e.eventName}'`)
    .join(', ');
  const allNames = eventSchema.events.map((e) => `'${e.eventName}'`).join(', ');

  return `// AUTO-GENERATED from contracts/events/turn-events.schema.json by scripts/generate-contracts.mjs. DO NOT EDIT.
export const TURN_EVENT_SCHEMA_VERSION = ${eventSchema.schemaVersion || 1}

export const TURN_EVENT_TYPES = Object.freeze({
${eventLines}
})

export const ALL_TURN_EVENT_NAMES = Object.freeze([${allNames}])
export const TERMINAL_TURN_EVENT_NAMES = Object.freeze([${terminalList}])

export function isTerminalTurnEvent(type) {
  return TERMINAL_TURN_EVENT_NAMES.includes(type)
}
`;
}

function renderEventsDts(eventSchema) {
  const union = eventSchema.events.map((e) => `  | '${e.eventName}'`).join('\n');
  const props = eventSchema.events
    .map((e) => `  readonly ${e.enumName}: '${e.eventName}';`)
    .join('\n');

  return `// AUTO-GENERATED from contracts/events/turn-events.schema.json by scripts/generate-contracts.mjs. DO NOT EDIT.
export declare const TURN_EVENT_SCHEMA_VERSION: number;

export type TurnEventTypeName =
${union};

export interface TurnEventEnvelope<T extends TurnEventTypeName = TurnEventTypeName, P = Record<string, unknown>> {
  readonly turnId: number;
  readonly seq: number;
  readonly schemaVersion: number;
  readonly type: T;
  readonly payload: P;
  readonly timestampMs: number;
}

export declare const TURN_EVENT_TYPES: {
${props}
};

export declare const ALL_TURN_EVENT_NAMES: readonly TurnEventTypeName[];
export declare const TERMINAL_TURN_EVENT_NAMES: readonly TurnEventTypeName[];
export declare function isTerminalTurnEvent(type: string): boolean;
`;
}

function renderApiPathsJs(endpoints) {
  const entries = endpoints
    .map(
      (ep) =>
        `  ${ep.operationId}: Object.freeze({ method: '${ep.method}', path: '${ep.path}' }),`
    )
    .join('\n');

  return `// AUTO-GENERATED from contracts/generated/openapi.yaml by scripts/generate-contracts.mjs. DO NOT EDIT.
export const API_ENDPOINTS = Object.freeze({
${entries}
})

export function buildApiPath(template, params = {}) {
  return String(template).replace(/\\{([a-zA-Z0-9_]+)\\}/g, (_, key) => {
    if (params[key] === undefined || params[key] === null) {
      throw new Error(\`Missing path parameter: \${key}\`)
    }
    return encodeURIComponent(String(params[key]))
  })
}
`;
}

function renderApiPathsDts(endpoints) {
  const entries = endpoints
    .map(
      (ep) =>
        `  readonly ${ep.operationId}: { readonly method: '${ep.method}'; readonly path: '${ep.path}' };`
    )
    .join('\n');

  return `// AUTO-GENERATED from contracts/generated/openapi.yaml by scripts/generate-contracts.mjs. DO NOT EDIT.
export declare const API_ENDPOINTS: {
${entries}
};

export declare function buildApiPath(
  template: string,
  params?: Record<string, string | number>
): string;
`;
}

function renderValidatorsJs() {
  return `// AUTO-GENERATED by scripts/generate-contracts.mjs. DO NOT EDIT.
import { ALL_TURN_EVENT_NAMES, TURN_EVENT_SCHEMA_VERSION } from './events.js'

export class ContractViolationError extends Error {
  constructor(contractName, reason, payload) {
    super(\`Contract violation [\${contractName}]: \${reason}\`)
    this.name = 'ContractViolationError'
    this.contractName = contractName
    this.reason = reason
    this.payload = payload
  }
}

function isPlainObject(v) {
  return v !== null && typeof v === 'object' && !Array.isArray(v)
}

export function validateErrorEnvelope(value) {
  if (!isPlainObject(value)) {
    throw new ContractViolationError('ApiErrorResponse', 'expected object', value)
  }
  if (typeof value.code !== 'string' || !value.code.trim()) {
    throw new ContractViolationError('ApiErrorResponse', 'missing string code', value)
  }
  if (typeof value.message !== 'string') {
    throw new ContractViolationError('ApiErrorResponse', 'missing string message', value)
  }
  return {
    code: value.code,
    message: value.message,
    data: value.data === undefined ? null : value.data,
    traceId: typeof value.traceId === 'string' ? value.traceId : '',
  }
}

export function validateTurnSubmitResult(value) {
  if (!isPlainObject(value)) {
    throw new ContractViolationError('TurnSubmitResult', 'expected object', value)
  }
  const turnId = Number(value.turnId)
  if (!Number.isInteger(turnId) || turnId <= 0) {
    throw new ContractViolationError('TurnSubmitResult', 'turnId must be positive integer', value)
  }
  if (typeof value.status !== 'string' || !value.status.trim()) {
    throw new ContractViolationError('TurnSubmitResult', 'missing status', value)
  }
  return value
}

export function validateTurnEventEnvelope(value) {
  if (!isPlainObject(value)) {
    throw new ContractViolationError('TurnEventEnvelope', 'expected object', value)
  }
  const turnId = Number(value.turnId)
  const seq = Number(value.seq)
  const schemaVersion = value.schemaVersion === undefined ? TURN_EVENT_SCHEMA_VERSION : Number(value.schemaVersion)
  if (!Number.isInteger(turnId) || turnId <= 0) {
    throw new ContractViolationError('TurnEventEnvelope', 'turnId must be positive integer', value)
  }
  if (!Number.isInteger(seq) || seq < 0) {
    throw new ContractViolationError('TurnEventEnvelope', 'seq must be non-negative integer', value)
  }
  if (!ALL_TURN_EVENT_NAMES.includes(value.type)) {
    throw new ContractViolationError('TurnEventEnvelope', \`unknown event type: \${String(value.type)}\`, value)
  }
  if (!isPlainObject(value.payload)) {
    throw new ContractViolationError('TurnEventEnvelope', 'payload must be object', value)
  }
  return {
    turnId,
    seq,
    schemaVersion,
    type: value.type,
    payload: value.payload,
    timestampMs: Number(value.timestampMs) || Date.now(),
  }
}

export function validateTurnEventsResponse(value) {
  if (!isPlainObject(value)) {
    throw new ContractViolationError('TurnEventsResponse', 'expected object', value)
  }
  if (!Array.isArray(value.events)) {
    throw new ContractViolationError('TurnEventsResponse', 'events must be array', value)
  }
  const events = value.events.map(validateTurnEventEnvelope)
  return { ...value, events }
}

export function validateAuthTokenResponse(value) {
  if (!isPlainObject(value)) {
    throw new ContractViolationError('AuthTokenResponse', 'expected object', value)
  }
  if (typeof value.accessToken !== 'string' || !value.accessToken.trim()) {
    throw new ContractViolationError('AuthTokenResponse', 'missing accessToken', value)
  }
  return value
}

export function validateAiUsageSummary(value) {
  if (!isPlainObject(value)) {
    throw new ContractViolationError('AiUsageSummary', 'expected object', value)
  }
  if (!isPlainObject(value.totals) || !Array.isArray(value.breakdown)) {
    throw new ContractViolationError('AiUsageSummary', 'totals object and breakdown array required', value)
  }
  return value
}
`;
}

function renderValidatorsDts() {
  return `// AUTO-GENERATED by scripts/generate-contracts.mjs. DO NOT EDIT.
import type { TurnEventEnvelope } from './events';

export declare class ContractViolationError extends Error {
  readonly contractName: string;
  readonly reason: string;
  readonly payload: unknown;
  constructor(contractName: string, reason: string, payload?: unknown);
}

export interface ApiErrorResponse {
  readonly code: string;
  readonly message: string;
  readonly data: unknown;
  readonly traceId: string;
}

export declare function validateErrorEnvelope(value: unknown): ApiErrorResponse;
export declare function validateTurnSubmitResult(value: unknown): Record<string, unknown>;
export declare function validateTurnEventEnvelope(value: unknown): TurnEventEnvelope;
export declare function validateTurnEventsResponse(value: unknown): Record<string, unknown>;
export declare function validateAuthTokenResponse(value: unknown): Record<string, unknown>;
export declare function validateAiUsageSummary(value: unknown): Record<string, unknown>;
`;
}

function renderIndexJs() {
  return `// AUTO-GENERATED by scripts/generate-contracts.mjs. DO NOT EDIT.
export * from './errors.js'
export * from './events.js'
export * from './api-paths.js'
export * from './validators.js'
`;
}

function renderIndexDts() {
  return `// AUTO-GENERATED by scripts/generate-contracts.mjs. DO NOT EDIT.
export * from './errors';
export * from './events';
export * from './api-paths';
export * from './validators';
`;
}

export function buildGeneratedOutputs(rootDir = process.cwd()) {
  const errorsPath = path.join(rootDir, 'contracts/errors.yaml');
  const eventsPath = path.join(rootDir, 'contracts/events/turn-events.schema.json');
  const openApiPath = path.join(rootDir, 'contracts/generated/openapi.yaml');

  const errorsSpec = parseErrorsYaml(fs.readFileSync(errorsPath, 'utf8'));
  const eventSchema = JSON.parse(fs.readFileSync(eventsPath, 'utf8'));
  if (!Array.isArray(eventSchema.events) || eventSchema.events.length === 0) {
    throw new Error('contracts/events/turn-events.schema.json 缺少非空 events 数组');
  }
  const endpoints = parseOpenApiPaths(fs.readFileSync(openApiPath, 'utf8'));

  const files = new Map([
    [
      'ruoyi-backend/ruoyi-admin/src/main/java/com/ruoyi/knows/contract/KnowsErrorCode.java',
      renderJavaErrorCode(errorsSpec),
    ],
    ['packages/frontend-contracts/errors.js', renderErrorsJs(errorsSpec)],
    ['packages/frontend-contracts/errors.d.ts', renderErrorsDts(errorsSpec)],
    ['packages/frontend-contracts/events.js', renderEventsJs(eventSchema)],
    ['packages/frontend-contracts/events.d.ts', renderEventsDts(eventSchema)],
    ['packages/frontend-contracts/api-paths.js', renderApiPathsJs(endpoints)],
    ['packages/frontend-contracts/api-paths.d.ts', renderApiPathsDts(endpoints)],
    ['packages/frontend-contracts/validators.js', renderValidatorsJs()],
    ['packages/frontend-contracts/validators.d.ts', renderValidatorsDts()],
    ['packages/frontend-contracts/index.js', renderIndexJs()],
    ['packages/frontend-contracts/index.d.ts', renderIndexDts()],
  ]);

  return { errorsSpec, eventSchema, endpoints, files };
}

export function generateContracts({ rootDir = process.cwd(), check = false } = {}) {
  const { errorsSpec, eventSchema, endpoints, files } = buildGeneratedOutputs(rootDir);
  const drifted = [];
  const written = [];

  for (const [relPath, expected] of files.entries()) {
    const fullPath = path.join(rootDir, relPath);
    const normalizedExpected = normalizeLf(expected);
    if (check) {
      if (!fs.existsSync(fullPath)) {
        drifted.push(`${relPath} (缺失生成物)`);
        continue;
      }
      const actual = normalizeLf(fs.readFileSync(fullPath, 'utf8'));
      if (actual !== normalizedExpected) {
        drifted.push(`${relPath} (内容与契约真源漂移，请运行 node scripts/generate-contracts.mjs)`);
      }
    } else {
      fs.mkdirSync(path.dirname(fullPath), { recursive: true });
      fs.writeFileSync(fullPath, normalizedExpected, 'utf8');
      written.push(relPath);
    }
  }

  return {
    ok: drifted.length === 0,
    check,
    errorCodeCount: errorsSpec.errors.length,
    eventCount: eventSchema.events.length,
    endpointCount: endpoints.length,
    generatedCount: files.size,
    written,
    drifted,
  };
}

const isMain = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;
if (isMain) {
  const check = process.argv.includes('--check');
  try {
    const res = generateContracts({ check });
    if (check) {
      if (res.ok) {
        console.log(
          `[PASS] generate-contracts --check: ${res.generatedCount} 份生成物零漂移（错误码 ${res.errorCodeCount} / 事件 ${res.eventCount} / 端点 ${res.endpointCount}）`
        );
      } else {
        console.error('[FAIL] generate-contracts --check 发现契约漂移:');
        for (const item of res.drifted) console.error(`  - ${item}`);
        process.exitCode = 1;
      }
    } else {
      console.log(
        `[OK] 已生成 ${res.written.length} 份契约产物（错误码 ${res.errorCodeCount} / 事件 ${res.eventCount} / 端点 ${res.endpointCount}）`
      );
    }
  } catch (err) {
    console.error(`[FAIL] generate-contracts: ${err.message}`);
    process.exitCode = 1;
  }
}
