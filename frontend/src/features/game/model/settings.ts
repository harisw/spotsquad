import type { ClientMessage, GameMode } from "./messages";

/** What the host picks before a round. `daily` is a puzzle's date; null means a random level of that difficulty. */
export type RoundSettings = { difficulty: number; mode: GameMode; daily: string | null };

export const DEFAULT_SETTINGS: RoundSettings = { difficulty: 2, mode: "COZY", daily: null };

export const MODES = [
  { value: "COZY", name: "Cozy", hint: "No clock" },
  { value: "TIME_ATTACK", name: "Time attack", hint: "2 minutes" },
] as const satisfies readonly { value: GameMode; name: string; hint: string }[];

/** A daily puzzle comes with its own difficulty, so it is a different message. */
export function startMessage({ difficulty, mode, daily }: RoundSettings): ClientMessage {
  return daily === null ? { type: "start", difficulty, mode } : { type: "start_daily", date: daily, mode };
}

export function modeName(mode: GameMode): string {
  return MODES.find((m) => m.value === mode)?.name ?? mode;
}
