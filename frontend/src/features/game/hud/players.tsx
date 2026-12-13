import type { CSSProperties } from "react";
import type { RoomState } from "../model/state";
import styles from "./hud.module.css";

const MAX_PLAYERS = 4;
// One colour per seat, from the palette (the fourth is a navy tint, so four players never share one).
const SEAT_COLOURS = ["#bc8764", "#f4bf98", "#fae4c2", "#a9bcd8"] as const;

export function seatColour(room: RoomState, playerId: string): string {
  const seat = room.players.findIndex((p) => p.id === playerId);
  return SEAT_COLOURS[Math.max(0, seat) % SEAT_COLOURS.length];
}

export function Avatar({ name, colour, size = "m" }: { name: string; colour: string; size?: "s" | "m" }) {
  return (
    <span className={styles.avatar} data-size={size} style={{ "--seat": colour } as CSSProperties} aria-hidden="true">
      {name.charAt(0).toUpperCase()}
    </span>
  );
}

export function Players({ room }: { room: RoomState }) {
  const openSeats = Math.max(0, MAX_PLAYERS - room.players.length);
  return (
    <ul className={styles.seats} aria-label="Players">
      {room.players.map((p) => {
        const found = room.found.filter((f) => f.by === p.id).length;
        return (
          <li key={p.id} className={styles.seat} data-offline={!p.online || undefined}>
            <Avatar name={p.nickname} colour={seatColour(room, p.id)} />
            <span className={styles.seatName}>
              {p.nickname}
              {p.id === room.youId && <span className={styles.you}>you</span>}
            </span>
            {p.id === room.hostId && (
              <span className={styles.crown} title="Host" aria-label="host">
                👑
              </span>
            )}
            {!p.online && <span className={styles.offline}>away</span>}
            {room.level && (
              <span className={styles.score} key={found} aria-label={`${found} found`}>
                {found}
              </span>
            )}
          </li>
        );
      })}
      {Array.from({ length: openSeats }, (_, i) => (
        <li key={`open-${i}`} className={`${styles.seat} ${styles.openSeat}`}>
          <span className={styles.avatar} data-size="m" aria-hidden="true">
            +
          </span>
          <span className={styles.seatName}>Open seat</span>
        </li>
      ))}
    </ul>
  );
}
