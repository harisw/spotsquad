// Every sound is synthesised here, so a phone has no audio files to download or decode.
import type { SoundCue } from "../model/sound-cues";

export type Sound = SoundCue | "tick";

export type SoundEngine = {
  play: (sound: Sound) => void;
  /** Call it from the click itself: a phone only lets audio start inside a user gesture. */
  setMuted: (muted: boolean) => void;
  dispose: () => void;
};

type Note = {
  at: number; // seconds on the audio clock
  midi: number;
  length: number;
  volume: number;
  wave?: OscillatorType;
  slideTo?: number; // midi: bends the pitch over the note
};

const GESTURES = ["click", "touchend", "keydown"] as const;

// The tune: a music box in C major over a soft bass, eight bars that loop. One entry per eighth note, 0 is a rest.
const MELODY = [
  76, 0, 79, 0, 84, 0, 79, 0,   81, 0, 79, 76, 0, 0, 72, 0,
  74, 0, 77, 0, 81, 0, 77, 0,   79, 0, 0, 74, 76, 0, 0, 0,
  76, 0, 79, 0, 84, 0, 86, 0,   88, 0, 86, 84, 0, 0, 81, 0,
  77, 0, 81, 0, 79, 0, 74, 0,   72, 0, 0, 0, 0, 0, 0, 0,
];
const BASS = [48, 45, 50, 43, 48, 45, 41, 48]; // one root a bar
const EIGHTH = 0.3; // seconds: 100 beats a minute
const LOOK_AHEAD = 0.4; // notes are queued this far ahead, so a late timer doesn't stutter
const SCHEDULE_MS = 100;

export function createSoundEngine(initiallyMuted: boolean): SoundEngine {
  let context: AudioContext | null = null;
  let muted = initiallyMuted;
  let step = 0;
  let nextAt = 0;

  function note(ctx: AudioContext, { at, midi, length, volume, wave = "sine", slideTo }: Note) {
    const oscillator = ctx.createOscillator();
    const gain = ctx.createGain();
    oscillator.type = wave;
    oscillator.frequency.setValueAtTime(frequency(midi), at);
    if (slideTo !== undefined) oscillator.frequency.exponentialRampToValueAtTime(frequency(slideTo), at + length);
    // A quick attack and a long fade: a plucked, bell-like shape without clicks at either end.
    gain.gain.setValueAtTime(0.0001, at);
    gain.gain.exponentialRampToValueAtTime(volume, at + 0.01);
    gain.gain.exponentialRampToValueAtTime(0.0001, at + length);
    oscillator.connect(gain).connect(ctx.destination);
    oscillator.start(at);
    oscillator.stop(at + length);
  }

  function scheduleMusic() {
    if (!context || context.state !== "running" || muted) return;
    nextAt = Math.max(nextAt, context.currentTime); // after a pause, carry on from now instead of catching up
    while (nextAt < context.currentTime + LOOK_AHEAD) {
      const midi = MELODY[step];
      if (midi) {
        note(context, { at: nextAt, midi, length: 0.9, volume: 0.05 });
        note(context, { at: nextAt, midi: midi + 12, length: 0.25, volume: 0.012 }); // the music box's shimmer
      }
      if (step % 4 === 0) {
        const root = BASS[Math.floor(step / 8)];
        note(context, { at: nextAt, midi: step % 8 === 0 ? root : root + 7, length: 0.8, volume: 0.06, wave: "triangle" });
      }
      step = (step + 1) % MELODY.length;
      nextAt += EIGHTH;
    }
  }

  /** Starts or resumes the audio. Silent in a hidden tab and when muted, which also saves a phone's battery. */
  function wake() {
    if (muted || document.hidden) return;
    context ??= new AudioContext();
    if (context.state !== "running") void context.resume().catch(() => {}); // refused: the next gesture tries again
  }

  function sleep() {
    void context?.suspend();
  }

  function onVisibilityChange() {
    if (document.hidden) sleep();
    else wake();
  }

  GESTURES.forEach((type) => window.addEventListener(type, wake, true));
  document.addEventListener("visibilitychange", onVisibilityChange);
  const timer = setInterval(scheduleMusic, SCHEDULE_MS);
  // Coming from the lobby, the player has already clicked. After a reload they haven't, and the first tap starts it.
  if (navigator.userActivation?.hasBeenActive) wake();

  return {
    play(sound) {
      // Dropped rather than queued when the audio isn't running: a late effect is worse than none.
      if (!context || context.state !== "running" || muted) return;
      const ctx = context;
      const at = ctx.currentTime;
      switch (sound) {
        case "found": // a bright run up
          [76, 79, 84, 88].forEach((midi, i) => note(ctx, { at: at + i * 0.07, midi, length: 0.35, volume: 0.14 }));
          break;
        case "miss": // a soft "boop" going down
          note(ctx, { at, midi: 58, slideTo: 46, length: 0.25, volume: 0.2, wave: "triangle" });
          break;
        case "tick":
          note(ctx, { at, midi: 93, length: 0.09, volume: 0.12, wave: "triangle" });
          break;
        case "time_up": // three falling notes
          [72, 67, 60].forEach((midi, i) =>
            note(ctx, { at: at + i * 0.22, midi, length: i === 2 ? 0.8 : 0.25, volume: 0.18, wave: "triangle" }),
          );
          break;
        default:
          assertNever(sound);
      }
    },
    setMuted(next) {
      muted = next;
      if (muted) sleep();
      else wake();
    },
    dispose() {
      clearInterval(timer);
      GESTURES.forEach((type) => window.removeEventListener(type, wake, true));
      document.removeEventListener("visibilitychange", onVisibilityChange);
      void context?.close();
      context = null;
    },
  };
}

function frequency(midi: number) {
  return 440 * 2 ** ((midi - 69) / 12);
}

function assertNever(x: never): never {
  throw new Error(`Unhandled sound: ${String(x)}`);
}
