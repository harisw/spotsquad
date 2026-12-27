"use client";

import { useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { api, unwrap } from "@/shared/api/client";
import styles from "./lobby.module.css";

export function StartForm({ joinCode }: { joinCode?: string }) {
  const router = useRouter();
  const [nickname, setNickname] = useState("");
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const { submitter } = event.nativeEvent as SubmitEvent;
    const solo = submitter?.getAttribute("value") === "solo";
    setPending(true);
    setError(null);
    try {
      await unwrap(api.POST("/api/session", { body: { nickname } }));
      if (joinCode) {
        router.push(`/room/${joinCode}`);
        return;
      }
      const { code } = await unwrap(api.POST("/api/rooms", { params: { query: { solo } } }));
      router.push(`/room/${code}`);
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
      <button className="btn btn--xl" type="submit" disabled={pending}>
        {pending ? "Opening the room…" : joinCode ? `Join room ${joinCode}` : "Create a room"}
        <svg className={styles.arrow} width="18" height="18" viewBox="0 0 24 24" aria-hidden="true">
          <path d="M5 12h13m-5-6 6 6-6 6" fill="none" stroke="currentColor" strokeWidth="2.6" strokeLinecap="round" strokeLinejoin="round" />
        </svg>
      </button>
      {!joinCode && (
        <button className="btn btn--ghost" type="submit" value="solo" disabled={pending}>
          Play solo
        </button>
      )}
      {error && (
        <p className={styles.error} role="alert">
          {error}
        </p>
      )}
    </form>
  );
}
