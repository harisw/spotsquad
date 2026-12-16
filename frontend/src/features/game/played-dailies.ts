import { useMemo, useSyncExternalStore } from "react";

// The server doesn't know who played what: there are no accounts. So this browser remembers it.
const KEY = "spotsquad.played-dailies";
const KEEP = 7; // older puzzles can't be picked any more

const listeners = new Set<() => void>();
let inMemory = ""; // for a browser that blocks storage: then it's remembered until the page is closed

/** The dates of the daily puzzles that were started from this browser. */
export function usePlayedDailies(): readonly string[] {
  const saved = useSyncExternalStore(subscribe, read, () => "");
  return useMemo(() => saved.split(",").filter(Boolean), [saved]);
}

export function markPlayed(date: string) {
  const dates = new Set([...read().split(",").filter(Boolean), date]);
  inMemory = [...dates].sort().slice(-KEEP).join(",");
  try {
    localStorage.setItem(KEY, inMemory);
  } catch {
    // Blocked: inMemory has it.
  }
  listeners.forEach((listener) => listener());
}

function read(): string {
  try {
    return localStorage.getItem(KEY) ?? inMemory;
  } catch {
    return inMemory;
  }
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  window.addEventListener("storage", listener); // another tab
  return () => {
    listeners.delete(listener);
    window.removeEventListener("storage", listener);
  };
}
