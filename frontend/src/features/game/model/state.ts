import type { ErrorCode, FoundObject, LevelInfo, Player, ServerMessage } from "./messages";

export type Phase = "LOBBY" | "PLAYING" | "FINISHED";

export type RoomState = {
  code: string;
  youId: string;
  phase: Phase;
  hostId: string | null;
  players: Player[];
  level: LevelInfo | null;
  found: FoundObject[];
  cooldownUntil: number; // epoch ms on this browser's clock
  lastMiss: { x: number; y: number; cooldownMs: number } | null;
  result: { elapsedMs: number; foundBy: Record<string, number> } | null;
  notice: ErrorCode | null;
};

// There is no room data until the first snapshot arrives, so the type says so.
export type GameState =
  | { status: "connecting" }
  | { status: "live"; room: RoomState }
  | { status: "closed"; reason: string; room: RoomState | null };

export type GameAction =
  | { type: "server"; msg: ServerMessage; receivedAt: number }
  | { type: "closed"; reason: string };

export const initialGameState: GameState = { status: "connecting" };

export function gameReducer(state: GameState, action: GameAction): GameState {
  switch (action.type) {
    case "closed":
      return { status: "closed", reason: action.reason, room: state.status === "live" ? state.room : null };
    case "server":
      return applyServerMessage(state, action.msg, action.receivedAt);
  }
}

function applyServerMessage(state: GameState, msg: ServerMessage, now: number): GameState {
  if (msg.type === "snapshot") {
    return live({
      code: msg.code, youId: msg.youId, phase: msg.state, hostId: msg.hostId,
      players: msg.players, level: msg.level, found: msg.found,
      cooldownUntil: 0, lastMiss: null, result: null, notice: null,
    });
  }
  if (state.status !== "live") return state; // a delta without a snapshot has nothing to apply to
  const room = state.room;

  switch (msg.type) {
    case "player_joined":
      return live({ ...room, players: upsertPlayer(room.players, msg.player) });
    case "player_left":
      return live({
        ...room,
        hostId: msg.hostId,
        players: room.players.map((p) => (p.id === msg.playerId ? { ...p, online: false } : p)),
      });
    case "round_started":
      return live({ ...room, phase: "PLAYING", level: msg.level, found: [], result: null, cooldownUntil: 0, lastMiss: null, notice: null });
    case "found":
      return live({ ...room, found: [...room.found, msg.found], notice: null });
    case "miss":
      return live({ ...room, lastMiss: { x: msg.x, y: msg.y, cooldownMs: msg.cooldownMs }, cooldownUntil: now + msg.cooldownMs });
    case "round_over":
      return live({ ...room, phase: "FINISHED", result: { elapsedMs: msg.elapsedMs, foundBy: msg.foundBy } });
    case "error":
      return live({ ...room, notice: msg.code });
    default:
      return assertNever(msg); // a new message type is a compile error here until handled
  }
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