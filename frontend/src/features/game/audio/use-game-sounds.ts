import { useEffect, useRef, useSyncExternalStore } from "react";
import { cuesBetween } from "../model/sound-cues";
import type { RoomState } from "../model/state";
import { createSoundEngine, type SoundEngine } from "./sound-engine";

const KEY = "spotsquad.muted";
const TICK_SECONDS = 10; // the countdown is heard for this long

const listeners = new Set<() => void>();
let inMemory = false; // for a browser that blocks storage

/** Plays the room's music and effects for as long as the room is on screen. */
export function useGameSounds(room: RoomState) {
  const muted = useSyncExternalStore(subscribe, readMuted, () => false);
  const engineRef = useRef<SoundEngine | null>(null);
  const previousRef = useRef(room);

  useEffect(() => {
    const engine = createSoundEngine(readMuted());
    engineRef.current = engine;
    return () => {
      engine.dispose();
      engineRef.current = null;
    };
  }, []);

  useEffect(() => {
    cuesBetween(previousRef.current, room).forEach((cue) => engineRef.current?.play(cue));
    previousRef.current = room;
  }, [room]);

  // One tick as each of the last seconds appears on the clock. A round that ends early clears endsAt, and the ticks with it.
  useEffect(() => {
    if (room.endsAt === null) return;
    const timers: ReturnType<typeof setTimeout>[] = [];
    for (let second = 1; second <= TICK_SECONDS; second++) {
      const wait = room.endsAt - second * 1000 - Date.now();
      if (wait >= 0) timers.push(setTimeout(() => engineRef.current?.play("tick"), wait));
    }
    return () => timers.forEach(clearTimeout);
  }, [room.endsAt]);

  function toggleMuted() {
    const next = !readMuted();
    engineRef.current?.setMuted(next); // here, not in an effect: unmuting has to happen inside the click
    inMemory = next;
    try {
      localStorage.setItem(KEY, String(next));
    } catch {
      // Blocked: inMemory has it.
    }
    listeners.forEach((listener) => listener());
  }

  return { muted, toggleMuted };
}

function readMuted(): boolean {
  try {
    const saved = localStorage.getItem(KEY);
    return saved === null ? inMemory : saved === "true";
  } catch {
    return inMemory;
  }
}

function subscribe(listener: () => void) {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
}
