import type { CSSProperties } from "react";
import type { RoomState } from "../model/state";
import { Avatar, seatColour } from "./players";
import styles from "./hud.module.css";

const CONFETTI_COLOURS = ["#bc8764", "#f4bf98", "#fae4c2", "#f7f2e8"];

export function RoundResult({
  room,
  result,
  isHost,
  onNext,
}: {
  room: RoomState;
  result: NonNullable<RoomState["result"]>;
  isHost: boolean;
  onNext: () => void;
}) {
  const ranking = room.players
    .map((p) => ({ player: p, count: result.foundBy[p.id] ?? 0 }))
    .sort((a, b) => b.count - a.count);
  const best = ranking[0]?.count ?? 0;
  const total = ranking.reduce((sum, r) => sum + r.count, 0);

  return (
    <div className={styles.overlay} role="dialog" aria-labelledby="round-over">
      <Confetti />
      <div className={styles.resultCard}>
        <p className={styles.resultKicker}>Round cleared</p>
        <h2 id="round-over" className={styles.resultTitle}>
          All {total} found in {(result.elapsedMs / 1000).toFixed(1)}{"\u00a0"}s
        </h2>
        <ol className={styles.ranking}>
          {ranking.map(({ player, count }) => (
            <li key={player.id} className={styles.rank}>
              <Avatar name={player.nickname} colour={seatColour(room, player.id)} />
              <span className={styles.rankName}>
                {player.nickname}
                {count === best && best > 0 && <span className={styles.badge}>Sharpest eye</span>}
              </span>
              <span className={styles.rankBar} aria-hidden="true">
                <span style={{ "--share": total ? count / total : 0, "--seat": seatColour(room, player.id) } as CSSProperties} />
              </span>
              <span className={styles.rankCount}>{count}</span>
            </li>
          ))}
        </ol>
        {isHost ? (
          <button className="btn btn--xl" onClick={onNext} autoFocus>
            Play the next level
          </button>
        ) : (
          <p className={styles.waiting}>Waiting for the host to pick the next level…</p>
        )}
      </div>
    </div>
  );
}

/** Pure CSS confetti: positions come from the index, so rendering stays deterministic. */
function Confetti() {
  return (
    <div className={styles.confetti} aria-hidden="true">
      {Array.from({ length: 28 }, (_, i) => (
        <span
          key={i}
          style={
            {
              left: `${(i * 37) % 100}%`,
              background: CONFETTI_COLOURS[i % CONFETTI_COLOURS.length],
              animationDelay: `${(i % 7) * 90}ms`,
              animationDuration: `${1600 + ((i * 53) % 900)}ms`,
              "--drift": `${((i * 29) % 80) - 40}px`,
              "--spin": `${((i * 71) % 2 ? 1 : -1) * (360 + ((i * 47) % 360))}deg`,
            } as CSSProperties
          }
        />
      ))}
    </div>
  );
}
