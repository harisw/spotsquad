"use client";

import { useEffect, useState } from "react";
import Link from "next/link";
import { useGameSocket } from "./connection/use-game-socket";
import { SceneView } from "./scene/scene-view";
import type { RoomState } from "./model/state";

export function GameRoom({ code }: { code: string }) {
  const { state, send } = useGameSocket(code);

  if (state.status === "connecting") return <p>Connecting to room {code}…</p>;
  if (state.status === "closed") {
    return (
      <main>
        <p role="alert">{state.reason}</p>
        <Link href={`/?room=${code}`}>Pick a nickname and join</Link>
      </main>
    );
  }
  return (
    <Room
      room={state.room}
      onStart={() => send({ type: "start" })}
      onPick={(x, y) => send({ type: "click", x, y })}
    />
  );
}

function Room({ room, onStart, onPick }: {
  room: RoomState;
  onStart: () => void;
  onPick: (x: number, y: number) => void;
}) {
  const coolingDown = useIsBefore(room.cooldownUntil);
  const isHost = room.hostId === room.youId;
  const nameOf = (id: string) => room.players.find((p) => p.id === id)?.nickname ?? "someone";

  return (
    <main>
      <h1>Room {room.code}</h1>
      <p>Send the address of this page to invite up to 3 friends.</p>
      <ul>
        {room.players.map((p) => (
          <li key={p.id}>
            {p.nickname}
            {p.id === room.hostId && " (host)"}
            {p.id === room.youId && " (you)"}
            {!p.online && " – offline"}
          </li>
        ))}
      </ul>

      {room.phase !== "PLAYING" &&
        (isHost ? (
          <button onClick={onStart}>{room.phase === "LOBBY" ? "Start" : "Next level"}</button>
        ) : (
          <p>Waiting for the host…</p>
        ))}

      {room.result && (
        <p>
          Done in {(room.result.elapsedMs / 1000).toFixed(1)} s.{" "}
          {Object.entries(room.result.foundBy).map(([id, n]) => `${nameOf(id)}: ${n}`).join(", ")}
        </p>
      )}

      {room.level && (
        <>
          <SceneView level={room.level} found={room.found} disabled={room.phase !== "PLAYING" || coolingDown} onPick={onPick} />
          <ul>
            {room.level.objects.map((o) => {
              const found = room.found.find((f) => f.slug === o.slug); // derived during render, never stored twice
              return (
                <li key={o.slug}>
                  {found ? "✔" : "☐"} {o.name}
                  {found && ` — ${nameOf(found.by)}`}
                </li>
              );
            })}
          </ul>
        </>
      )}

      {coolingDown && <p>Missed! Wait a moment…</p>}
      {room.notice && <p role="status">{room.notice}</p>}
    </main>
  );
}

/** True until the deadline passes; re-renders once when it does. */
function useIsBefore(deadline: number): boolean {
  const [now, setNow] = useState(0);
  useEffect(() => {
    const remaining = deadline - Date.now();
    if (remaining <= 0) return;
    const timer = setTimeout(() => setNow(Date.now()), remaining);
    return () => clearTimeout(timer);
  }, [deadline]);
  return now < deadline;
}