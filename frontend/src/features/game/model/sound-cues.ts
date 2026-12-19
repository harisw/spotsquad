import type { RoomState } from "./state";

export type SoundCue = "found" | "miss" | "time_up";

/** What just happened that should be heard. Comparing two states keeps sound out of the reducer. */
export function cuesBetween(before: RoomState, after: RoomState): SoundCue[] {
  const cues: SoundCue[] = [];
  if (after.found.length > before.found.length) cues.push("found"); // anyone's find: it's a shared list
  if (after.cooldownUntil > before.cooldownUntil) cues.push("miss"); // only ever your own
  // Only the change from PLAYING: joining a finished round stays quiet.
  if (before.phase === "PLAYING" && after.result?.end === "TIME_UP") cues.push("time_up");
  return cues;
}
