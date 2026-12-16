import type { ClientMessage, GameMode } from "./messages";

export type StartMessage = Extract<ClientMessage, { type: "start" | "start_daily" }>;

export type Puzzle = "daily" | "random";

/** What the host picks before a round. `date` says which daily puzzle, `difficulty` is for a random level. */
export type RoundSettings = { puzzle: Puzzle; date: string | null; difficulty: number; mode: GameMode };

export const DEFAULT_SETTINGS = { difficulty: 2, mode: "COZY" } as const satisfies Partial<RoundSettings>;

export const PUZZLES = [
  { value: "daily", name: "Daily puzzle", hint: "A new one every day" },
  { value: "random", name: "Random", hint: "Any scene" },
] as const satisfies readonly { value: Puzzle; name: string; hint: string }[];

export const MODES = [
  { value: "COZY", name: "Cozy", hint: "No clock" },
  { value: "TIME_ATTACK", name: "Time attack", hint: "2 minutes" },
] as const satisfies readonly { value: GameMode; name: string; hint: string }[];

/** A daily puzzle comes with its own difficulty, so it is a different message. Null while no day is picked. */
export function startMessage({ puzzle, date, difficulty, mode }: RoundSettings): StartMessage | null {
  if (puzzle === "random") return { type: "start", difficulty, mode };
  return date === null ? null : { type: "start_daily", date, mode };
}

export function modeName(mode: GameMode): string {
  return MODES.find((m) => m.value === mode)?.name ?? mode;
}
