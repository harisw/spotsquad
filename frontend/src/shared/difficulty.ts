// The numbers are the server's (Difficulty.java); the names are only for players.
export const DIFFICULTIES = [
  { value: 1, name: "Easy", hint: "Few, big objects" },
  { value: 2, name: "Normal", hint: "Smaller objects" },
  { value: 3, name: "Hard", hint: "Many tiny objects" },
] as const;

export function difficultyName(difficulty: number): string {
  return DIFFICULTIES.find((d) => d.value === difficulty)?.name ?? `Level ${difficulty}`;
}
