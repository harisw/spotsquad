import type { GameMode } from "./messages";

/** What the host picks before a round. */
export type RoundSettings = { difficulty: number; mode: GameMode };

export const DEFAULT_SETTINGS: RoundSettings = { difficulty: 2, mode: "COZY" };

// The numbers are the server's (Difficulty.java); the names are only for players.
export const DIFFICULTIES = [
  { value: 1, name: "Easy", hint: "Few, big objects" },
  { value: 2, name: "Normal", hint: "Smaller objects" },
  { value: 3, name: "Hard", hint: "Many tiny objects" },
] as const;

export const MODES = [
  { value: "COZY", name: "Cozy", hint: "No clock" },
  { value: "TIME_ATTACK", name: "Time attack", hint: "2 minutes" },
] as const satisfies readonly { value: GameMode; name: string; hint: string }[];

export function difficultyName(difficulty: number): string {
  return DIFFICULTIES.find((d) => d.value === difficulty)?.name ?? `Level ${difficulty}`;
}

export function modeName(mode: GameMode): string {
  return MODES.find((m) => m.value === mode)?.name ?? mode;
}
