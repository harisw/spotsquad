import type { ErrorCode, FoundObject, GameMode, Hint, LevelInfo, Player, Round, RoundResult, ServerMessage } from "./messages";

export type Phase = "LOBBY" | "PLAYING" | "FINISHED";

export type RoomState = {
  code: string;
  solo: boolean;
  youId: string;
  phase: Phase;
  hostId: string | null;
  players: Player[];
  level: LevelInfo | null;
  mode: GameMode | null;
  endsAt: number | null; // epoch ms on this browser's clock; null without a time limit
  found: FoundObject[];
  hintsLeft: number;
  lastHint: Hint | null;
  cooldownUntil: number; // epoch ms on this browser's clock
  lastMiss: { x: number; y: number; cooldownMs: number } | null;
  result: RoundResult | null;
  notice: ErrorCode | null;
};

// There is no room data until the first snapshot arrives, so the type says so.
export type GameState =
  | { status: "connecting" }
  | { status: "live"; room: RoomState }
  | { status: "reconnecting"; room: RoomState | null } // the socket dropped (a deploy, a network blip): a new one is on its way
  | { status: "closed"; reason: string; room: RoomState | null };

export type GameAction =
  | { type: "server"; msg: ServerMessage; receivedAt: number }
  | { type: "reconnecting" }
  | { type: "closed"; reason: string };

export const initialGameState: GameState = { status: "connecting" };

export function gameReducer(state: GameState, action: GameAction): GameState {
  switch (action.type) {
    case "reconnecting":
      return { status: "reconnecting", room: lastRoom(state) };
    case "closed":
      return { status: "closed", reason: action.reason, room: lastRoom(state) };
    case "server":
      return applyServerMessage(state, action.msg, action.receivedAt);
  }
}

function lastRoom(state: GameState): RoomState | null {
  return state.status === "connecting" ? null : state.room;
}

function applyServerMessage(state: GameState, msg: ServerMessage, now: number): GameState {
  if (msg.type === "snapshot") {
    return live({
      code: msg.code, solo: msg.solo, youId: msg.youId, phase: msg.state, hostId: msg.hostId,
      players: msg.players, ...roundFields(msg.round, now), found: msg.found, lastHint: null,
      cooldownUntil: 0, lastMiss: null, result: msg.result, notice: null,
    });
  }
  if (state.status !== "live") return state; // a delta without a snapshot has nothing to apply to
  const room = state.room;

  switch (msg.type) {
    case "player_joined":
      return live({ ...room, hostId: msg.hostId, players: upsertPlayer(room.players, msg.player) });
    case "player_left":
      return live({
        ...room,
        hostId: msg.hostId,
        players: room.players.map((p) => (p.id === msg.playerId ? { ...p, online: false } : p)),
      });
    case "round_started":
      return live({ ...room, phase: "PLAYING", ...roundFields(msg.round, now), found: [], lastHint: null, result: null, cooldownUntil: 0, lastMiss: null, notice: null });
    case "found":
      // Two backend replicas can publish a moment out of order: a find that arrives after round_over is already in the result.
      if (room.phase !== "PLAYING") return state;
      if (room.found.some((find) => find.slug === msg.found.slug)) return state; // the snapshot already had it
      return live({ ...room, found: [...room.found, msg.found], notice: null });
    case "miss":
      return live({ ...room, lastMiss: { x: msg.x, y: msg.y, cooldownMs: msg.cooldownMs }, cooldownUntil: now + msg.cooldownMs });
    case "hint":
      return live({ ...room, hintsLeft: msg.hintsLeft, lastHint: { slug: msg.slug, area: msg.area } });
    case "round_over":
      return live({ ...room, phase: "FINISHED", endsAt: null, result: msg.result });
    case "error":
      return live({ ...room, notice: msg.code });
    case "ping":
      return state; // only says the server is alive; the connection keeps track of that
    default:
      return assertNever(msg); // a new message type is a compile error here until handled
  }
}

function roundFields(round: Round | null, now: number): Pick<RoomState, "level" | "mode" | "endsAt" | "hintsLeft"> {
  if (!round) return { level: null, mode: null, endsAt: null, hintsLeft: 0 };
  return {
    level: round.level,
    mode: round.mode,
    endsAt: round.timeLeftMs === null ? null : now + round.timeLeftMs,
    hintsLeft: round.hintsLeft,
  };
}

function live(room: RoomState): GameState {
  return { status: "live", room };
}

function upsertPlayer(players: Player[], player: Player): Player[] {
  return players.some((p) => p.id === player.id)
    ? players.map((p) => (p.id === player.id ? player : p))
    : [...players, player];
}

function assertNever(x: never): never {
  throw new Error(`Unhandled message: ${JSON.stringify(x)}`);
}