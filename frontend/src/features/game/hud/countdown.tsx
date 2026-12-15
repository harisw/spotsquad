import { useEffect, useState } from "react";
import styles from "./hud.module.css";

const TICK_MS = 250; // finer than a second, so the display never appears to skip one
const LOW_SECONDS = 15;

/** Display only: the server decides when time is up. */
export function Countdown({ endsAt }: { endsAt: number }) {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), TICK_MS);
    return () => clearInterval(timer);
  }, []);

  const seconds = Math.max(0, Math.ceil((endsAt - now) / 1000));
  return (
    <span className={styles.countdown} role="timer" aria-label="Time left" data-low={seconds <= LOW_SECONDS || undefined}>
      {Math.floor(seconds / 60)}:{String(seconds % 60).padStart(2, "0")}
    </span>
  );
}
