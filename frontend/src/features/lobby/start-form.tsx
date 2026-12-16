"use client";

import { useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { api, unwrap } from "@/shared/api/client";
import { useDailies } from "@/shared/api/dailies";
import { PuzzlePicker } from "./puzzle-picker";
import styles from "./lobby.module.css";

export function StartForm({ joinCode }: { joinCode?: string }) {
  const router = useRouter();
  const [nickname, setNickname] = useState("");
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const dailies = useDailies();
  // undefined: nothing picked yet, so offer the newest daily. null: a random level, on purpose.
  const [picked, setPicked] = useState<string | null>();
  const daily = picked === undefined ? (dailies[0]?.date ?? null) : picked;

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setPending(true);
    setError(null);
    try {
      await unwrap(api.POST("/api/session", { body: { nickname } }));
      if (joinCode) {
        router.push(`/room/${joinCode}`);
        return;
      }
      const { code } = await unwrap(api.POST("/api/rooms"));
      router.push(daily ? `/room/${code}?daily=${daily}` : `/room/${code}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : "Something went wrong");
      setPending(false);
    }
  }

  const initial = nickname.trim().charAt(0).toUpperCase() || "?";

  return (
    <form className={styles.card} onSubmit={handleSubmit}>
      {joinCode && (
        <p className={styles.ticket}>
          You&apos;re invited to room <strong>{joinCode}</strong>
        </p>
      )}
      <label className={styles.label} htmlFor="nickname">
        Your nickname
      </label>
      <div className={styles.row}>
        {/* The avatar answers every keystroke: the first sign that this is a game, not a form. */}
        <span className={styles.avatar} aria-hidden="true" key={initial}>
          {initial}
        </span>
        <input
          id="nickname"
          className={styles.input}
          value={nickname}
          onChange={(e) => setNickname(e.target.value)}
          maxLength={20}
          placeholder="e.g. Sharp Eyes"
          autoComplete="nickname"
          required
        />
      </div>
      {!joinCode && dailies.length > 0 && <PuzzlePicker dailies={dailies} selected={daily} onSelect={setPicked} />}
      <button className="btn btn--xl" type="submit" disabled={pending}>
        {pending ? "Opening the room…" : joinCode ? `Join room ${joinCode}` : "Create a room"}
        <svg className={styles.arrow} width="18" height="18" viewBox="0 0 24 24" aria-hidden="true">
          <path d="M5 12h13m-5-6 6 6-6 6" fill="none" stroke="currentColor" strokeWidth="2.6" strokeLinecap="round" strokeLinejoin="round" />
        </svg>
      </button>
      {error && (
        <p className={styles.error} role="alert">
          {error}
        </p>
      )}
    </form>
  );
}
