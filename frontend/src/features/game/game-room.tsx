"use client";

import { useEffect, useState, type CSSProperties } from "react";
import Link from "next/link";
import { useGameSocket } from "./connection/use-game-socket";
import { SceneView } from "./scene/scene-view";
import type { ErrorCode } from "./model/messages";
import type { RoomState } from "./model/state";
import { Players } from "./hud/players";
import { ObjectList } from "./hud/object-list";
import { RoundResult } from "./hud/round-result";
import styles from "./hud/hud.module.css";

// The server sends codes; the player reads sentences. A Record over the union means a new code won't compile until it has one.
const NOTICE_TEXT: Record<ErrorCode, string> = {
  bad_message: "That didn't reach the game properly. Try again.",
  server_error: "Something broke on our side. Try again in a moment.",
  not_host: "Only the host can start the round.",
  already_playing: "A round is already running.",
  bad_click: "That click was outside the picture.",
  cooling_down: "Easy, still cooling down from the last miss.",
};

export function GameRoom({ code }: { code: string }) {
  const { state, send } = useGameSocket(code);

  if (state.status === "connecting") {
    return (
      <main className={styles.centre}>
        <div className={styles.message}>
          <span className={styles.searching} aria-hidden="true">
            🔍
          </span>
          <h1 className={styles.messageTitle}>Opening room {code}…</h1>
        </div>
      </main>
    );
  }
  if (state.status === "closed") {
    return (
      <main className={styles.centre}>
        <div className={styles.message} role="alert">
          <span className={styles.searching} data-still aria-hidden="true">
            🚪
          </span>
          <h1 className={styles.messageTitle}>{state.reason}</h1>
          <Link className="btn btn--xl" href={`/?room=${code}`}>
            Pick a nickname and join
          </Link>
        </div>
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
  const latestFound = room.found.at(-1);

  return (
    <main className={styles.room}>
      <header className={styles.topBar}>
        <Link href="/" className={styles.brand}>
          Hidden Object <span>Co-op</span>
        </Link>
        <InviteButton code={room.code} />
      </header>

      <div className={styles.layout}>
        <section className={styles.board} aria-label="The picture">
          {room.level ? (
            <div className={styles.scene} data-cooling={coolingDown || undefined}>
              <SceneView
                level={room.level}
                found={room.found}
                disabled={room.phase !== "PLAYING" || coolingDown}
                onPick={onPick}
              />

              {/* Effects are keyed by the event they show, so each one plays once when it arrives. */}
              {latestFound && room.phase === "PLAYING" && (
                <span
                  key={latestFound.slug}
                  className={styles.burst}
                  style={{
                    left: `${(latestFound.region.x + latestFound.region.w / 2) * 100}%`,
                    top: `${(latestFound.region.y + latestFound.region.h / 2) * 100}%`,
                  }}
                  aria-hidden="true"
                >
                  {Array.from({ length: 8 }, (_, i) => (
                    <i key={i} style={{ "--a": `${i * 45}deg` } as CSSProperties} />
                  ))}
                </span>
              )}
              {room.lastMiss && coolingDown && (
                <span
                  key={room.cooldownUntil}
                  className={styles.miss}
                  style={
                    {
                      left: `${room.lastMiss.x * 100}%`,
                      top: `${room.lastMiss.y * 100}%`,
                      "--cooldown": `${room.lastMiss.cooldownMs}ms`,
                    } as CSSProperties
                  }
                  aria-hidden="true"
                >
                  ✕
                </span>
              )}

              {latestFound && (
                <p key={`toast-${latestFound.slug}`} className={styles.toast} role="status">
                  <strong>{nameOf(latestFound.by)}</strong> found the {objectName(room, latestFound.slug)}
                </p>
              )}

              {room.phase === "FINISHED" && room.result && (
                <RoundResult room={room} result={room.result} isHost={isHost} onNext={onStart} />
              )}
            </div>
          ) : (
            <WaitingRoom room={room} isHost={isHost} onStart={onStart} />
          )}
          {coolingDown && (
            <p className={styles.cooldown} role="status">
              Missed! Catch your breath…
            </p>
          )}
        </section>

        <aside className={styles.side}>
          <section className={styles.panel} aria-labelledby="players-title">
            <div className={styles.panelHead}>
              <h2 id="players-title" className={styles.panelTitle}>
                Players
              </h2>
              <span className={styles.tally}>{room.players.length} / 4</span>
            </div>
            <Players room={room} />
          </section>
          {room.level && <ObjectList room={room} level={room.level} />}
        </aside>
      </div>

      {room.notice && (
        <p key={room.notice} className={styles.notice} role="alert">
          {NOTICE_TEXT[room.notice]}
        </p>
      )}
    </main>
  );
}

function objectName(room: RoomState, slug: string): string {
  return room.level?.objects.find((o) => o.slug === slug)?.name.toLowerCase() ?? slug;
}

function WaitingRoom({ room, isHost, onStart }: { room: RoomState; isHost: boolean; onStart: () => void }) {
  const others = room.players.length - 1;
  return (
    <div className={styles.waitingRoom}>
      <p className={styles.resultKicker}>Room {room.code}</p>
      <h1 className={styles.waitingTitle}>
        {others > 0 ? `${others + 1} searchers ready` : "Gather your searchers"}
      </h1>
      <p className={styles.waitingLead}>
        Copy the invite link and send it to up to three friends. Everyone shares one picture and one list.
      </p>
      {isHost ? (
        <button className="btn btn--xl" onClick={onStart}>
          Start the round
        </button>
      ) : (
        <p className={styles.waiting}>Waiting for the host to start…</p>
      )}
    </div>
  );
}

function InviteButton({ code }: { code: string }) {
  const [copied, setCopied] = useState(false);

  async function copyInvite() {
    try {
      await navigator.clipboard.writeText(window.location.href);
      setCopied(true);
      setTimeout(() => setCopied(false), 1800);
    } catch {
      // Clipboard refused (an insecure origin, say): the code on the button is still there to read out.
    }
  }

  return (
    <button className={`btn btn--navy ${styles.invite}`} onClick={copyInvite}>
      <span className={styles.code}>{code}</span>
      <span aria-live="polite">{copied ? "Link copied!" : "Copy invite link"}</span>
    </button>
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
