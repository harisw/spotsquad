import type { LevelInfo } from "../model/messages";
import type { RoomState } from "../model/state";
import { MeaningButton } from "./meaning-button";
import { Avatar, seatColour } from "./players";
import { ReportButton } from "./report-button";
import styles from "./hud.module.css";

export function ObjectList({ room, level }: { room: RoomState; level: LevelInfo }) {
  const total = level.objects.length;
  const foundCount = room.found.length;

  return (
    <section className={styles.panel} aria-labelledby="find-list">
      <div className={styles.panelHead}>
        <h2 id="find-list" className={styles.panelTitle}>
          Find these
        </h2>
        <span className={styles.tally}>
          {foundCount} / {total}
        </span>
      </div>
      <div className={styles.progress} aria-hidden="true">
        <span style={{ transform: `scaleX(${total ? foundCount / total : 0})` }} />
      </div>
      <ul className={styles.objects}>
        {level.objects.map((o) => {
          const found = room.found.find((f) => f.slug === o.slug); // derived during render, never stored twice
          const finder = found && room.players.find((p) => p.id === found.by);
          return (
            <li key={o.slug} className={styles.objectRow} data-found={found ? "" : undefined}>
              <span className={styles.check} aria-hidden="true">
                {found ? "✓" : ""}
              </span>
              <span className={styles.objectName}>{o.name}</span>
              {o.meaning && <MeaningButton name={o.name} meaning={o.meaning} />}
              {found && (
                <span className={styles.finder}>
                  <Avatar name={finder?.nickname ?? "?"} colour={seatColour(room, found.by)} size="s" />
                  <span className="visually-hidden">found by {finder?.nickname ?? "someone"}</span>
                </span>
              )}
            </li>
          );
        })}
      </ul>
      <ReportButton key={level.id} levelId={level.id} />
    </section>
  );
}
