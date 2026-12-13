"use client";

import { useRef, useState, type CSSProperties, type PointerEvent } from "react";
import styles from "./lobby.module.css";

// A warm-up toy for the lobby: objects hide in the dark until the glass passes over them.
// Positions are percentages of the field, placed by hand so nothing overlaps at any width.
const OBJECTS = [
  { name: "key", glyph: "🔑", x: 14, y: 22, size: 2.4, turn: -18 },
  { name: "glasses", glyph: "👓", x: 72, y: 16, size: 2.6, turn: 8 },
  { name: "guitar", glyph: "🎸", x: 46, y: 40, size: 3.2, turn: -24 },
  { name: "paper plane", glyph: "✈️", x: 84, y: 48, size: 2.4, turn: 20 },
  { name: "broom", glyph: "🧹", x: 22, y: 64, size: 3, turn: 14 },
  { name: "ladder", glyph: "🪜", x: 62, y: 74, size: 3, turn: -6 },
  { name: "umbrella", glyph: "☂️", x: 32, y: 42, size: 2.2, turn: 30 },
  { name: "clock", glyph: "🕰️", x: 86, y: 82, size: 2.4, turn: 0 },
  { name: "teddy bear", glyph: "🧸", x: 10, y: 86, size: 2.4, turn: -10 },
] as const;

export function SeekField() {
  const fieldRef = useRef<HTMLDivElement>(null);
  const [spotted, setSpotted] = useState<ReadonlySet<string>>(new Set());

  // Write the lens position straight into CSS variables: moving a lens must not re-render React.
  function moveLens(event: PointerEvent<HTMLDivElement>) {
    const field = fieldRef.current;
    if (!field) return;
    const rect = field.getBoundingClientRect();
    field.style.setProperty("--mx", `${event.clientX - rect.left}px`);
    field.style.setProperty("--my", `${event.clientY - rect.top}px`);
    field.dataset.tracking = "";
  }

  function stopTracking() {
    if (fieldRef.current) delete fieldRef.current.dataset.tracking;
  }

  function spot(name: string) {
    setSpotted((prev) => new Set(prev).add(name));
  }

  const allSpotted = spotted.size === OBJECTS.length;

  return (
    <div
      ref={fieldRef}
      className={styles.field}
      onPointerMove={moveLens}
      onPointerLeave={stopTracking}
      data-done={allSpotted || undefined}
    >
      <p className={styles.counter} aria-live="polite">
        {allSpotted ? "All found. You're ready." : `Warm-up: ${spotted.size} / ${OBJECTS.length} spotted`}
      </p>

      <ul className={styles.objects}>
        {OBJECTS.map((o) => (
          <li key={o.name} style={placeAt(o)}>
            <button
              type="button"
              className={styles.object}
              data-spotted={spotted.has(o.name) || undefined}
              onClick={() => spot(o.name)}
              aria-label={spotted.has(o.name) ? `${o.name}, spotted` : `Spot the ${o.name}`}
            >
              {o.glyph}
            </button>
          </li>
        ))}
      </ul>

      {/* The same objects again, lit and sharp, shown only inside the lens by a mask. */}
      <ul className={`${styles.objects} ${styles.lit}`} aria-hidden="true">
        {OBJECTS.map((o) => (
          <li key={o.name} style={placeAt(o)}>
            <span className={styles.object}>{o.glyph}</span>
          </li>
        ))}
      </ul>

      <div className={styles.lens} aria-hidden="true">
        <span className={styles.handle} />
      </div>
    </div>
  );
}

function placeAt(o: (typeof OBJECTS)[number]): CSSProperties {
  return {
    left: `${o.x}%`,
    top: `${o.y}%`,
    fontSize: `${o.size}rem`,
    ["--turn" as string]: `${o.turn}deg`,
  };
}
