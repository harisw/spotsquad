import type { RoomState } from "../model/state";
import { difficultyName } from "@/shared/difficulty";
import { modeName } from "../model/settings";
import { Countdown } from "./countdown";
import { GiveUpButton } from "./give-up-button";
import styles from "./hud.module.css";

/** Above the picture, so the clock stays in view on a phone too. */
export function RoundBar({ room, isHost, onHint, onGiveUp }: {
  room: RoomState;
  isHost: boolean;
  onHint: () => void;
  onGiveUp: () => void;
}) {
  if (!room.level || !room.mode) return null;
  return (
    <div className={styles.roundBar}>
      <p>
        {difficultyName(room.level.difficulty)} · {modeName(room.mode)}
      </p>
      {room.endsAt !== null && <Countdown key={room.endsAt} endsAt={room.endsAt} />}
      {room.phase === "PLAYING" && (
        <div className={styles.roundActions}>
          <button className={`btn ${styles.roundAction}`} onClick={onHint} disabled={room.hintsLeft === 0}>
            Hint ({room.hintsLeft} left)
          </button>
          {isHost && <GiveUpButton onGiveUp={onGiveUp} />}
        </div>
      )}
    </div>
  );
}
