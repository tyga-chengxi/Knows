// AUTO-GENERATED from contracts/events/turn-events.schema.json by scripts/generate-contracts.mjs. DO NOT EDIT.
export declare const TURN_EVENT_SCHEMA_VERSION: number;

export type TurnEventTypeName =
  | 'turn.started'
  | 'intent'
  | 'citation'
  | 'delta'
  | 'score'
  | 'usage'
  | 'heartbeat'
  | 'error'
  | 'done';

export interface TurnEventEnvelope<T extends TurnEventTypeName = TurnEventTypeName, P = Record<string, unknown>> {
  readonly turnId: number;
  readonly seq: number;
  readonly schemaVersion: number;
  readonly type: T;
  readonly payload: P;
  readonly timestampMs: number;
}

export declare const TURN_EVENT_TYPES: {
  readonly TURN_STARTED: 'turn.started';
  readonly INTENT: 'intent';
  readonly CITATION: 'citation';
  readonly DELTA: 'delta';
  readonly SCORE: 'score';
  readonly USAGE: 'usage';
  readonly HEARTBEAT: 'heartbeat';
  readonly ERROR: 'error';
  readonly DONE: 'done';
};

export declare const ALL_TURN_EVENT_NAMES: readonly TurnEventTypeName[];
export declare const TERMINAL_TURN_EVENT_NAMES: readonly TurnEventTypeName[];
export declare function isTerminalTurnEvent(type: string): boolean;
