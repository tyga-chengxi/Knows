// AUTO-GENERATED from contracts/events/turn-events.schema.json by scripts/generate-contracts.mjs. DO NOT EDIT.
export const TURN_EVENT_SCHEMA_VERSION = 1

export const TURN_EVENT_TYPES = Object.freeze({
  TURN_STARTED: 'turn.started',
  INTENT: 'intent',
  CITATION: 'citation',
  DELTA: 'delta',
  SCORE: 'score',
  USAGE: 'usage',
  HEARTBEAT: 'heartbeat',
  ERROR: 'error',
  DONE: 'done',
})

export const ALL_TURN_EVENT_NAMES = Object.freeze(['turn.started', 'intent', 'citation', 'delta', 'score', 'usage', 'heartbeat', 'error', 'done'])
export const TERMINAL_TURN_EVENT_NAMES = Object.freeze(['error', 'done'])

export function isTerminalTurnEvent(type) {
  return TERMINAL_TURN_EVENT_NAMES.includes(type)
}
