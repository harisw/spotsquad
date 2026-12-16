import { useEffect, useState } from "react";
import type { components } from "@/contracts/openapi";
import { api, unwrap } from "./client";

export type DailiesOfWeek = components["schemas"]["DailiesOfWeek"];

export type Dailies = { status: "loading" } | { status: "failed" } | { status: "ready"; week: DailiesOfWeek };

/** This week's dailies. Asked for again when `refreshKey` changes: a page can stay open past midnight. */
export function useDailies(refreshKey: string): Dailies {
  const [dailies, setDailies] = useState<Dailies>({ status: "loading" });
  useEffect(() => {
    let cancelled = false;
    unwrap(api.GET("/api/dailies"))
      .then((week) => {
        if (!cancelled) setDailies({ status: "ready", week });
      })
      .catch((e: unknown) => {
        console.error("Couldn't load the daily puzzles", e);
        // An older answer is still better than none.
        if (!cancelled) setDailies((known) => (known.status === "ready" ? known : { status: "failed" }));
      });
    return () => {
      cancelled = true;
    };
  }, [refreshKey]);
  return dailies;
}
