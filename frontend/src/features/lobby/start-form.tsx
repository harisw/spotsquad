"use client";

import { useState, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { api, unwrap } from "@/shared/api/client";

export function StartForm({ joinCode }: { joinCode?: string }) {
  const router = useRouter();
  const [nickname, setNickname] = useState("");
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setPending(true);
    setError(null);
    try {
      await unwrap(api.POST("/api/session", { body: { nickname } }));
      const code = joinCode ?? (await unwrap(api.POST("/api/rooms"))).code;
      router.push(`/room/${code}`);
    } catch (e) {
      setError(e instanceof Error ? e.message : "Something went wrong");
      setPending(false);
    }
  }

  return (
    <form onSubmit={handleSubmit}>
      <label>
        Nickname <input value={nickname} onChange={(e) => setNickname(e.target.value)} maxLength={20} required />
      </label>
      <button type="submit" disabled={pending}>
        {joinCode ? `Join room ${joinCode}` : "Create a room"}
      </button>
      {error && <p role="alert">{error}</p>}
    </form>
  );
}