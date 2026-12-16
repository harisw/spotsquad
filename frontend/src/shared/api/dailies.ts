import { useEffect, useState } from "react";
import type { components } from "@/contracts/openapi";
import { difficultyName } from "@/shared/difficulty";
import { api, unwrap } from "./client";

/** A daily puzzle as a choice the host can make. `date` is its id. */
export type DailyOption = { date: string; name: string; hint: string };

/** This week's dailies, newest first. Empty while loading, and when there are none: a random level always works. */
export function useDailies(): DailyOption[] {
  const [dailies, setDailies] = useState<DailyOption[]>([]);
  useEffect(() => {
    let cancelled = false;
    unwrap(api.GET("/api/dailies"))
      .then((week) => {
        if (!cancelled) setDailies(toOptions(week));
      })
      .catch((e: unknown) => console.error("Couldn't load the daily puzzles", e)); // extra choices, not worth an error
    return () => {
      cancelled = true;
    };
  }, []);
  return dailies;
}

function toOptions({ today, dailies }: components["schemas"]["DailiesOfWeek"]): DailyOption[] {
  return dailies.map(({ date, difficulty, theme }) => ({
    date,
    name: date === today ? "Today's puzzle" : weekday(date),
    hint: `${themeName(theme)} · ${difficultyName(difficulty)}`,
  }));
}

/** "korean-village" -> "Korean village" */
function themeName(slug: string): string {
  return slug.charAt(0).toUpperCase() + slug.slice(1).replaceAll("-", " ");
}

/** Read and shown in UTC, so the browser's time zone can't move the date to the day before. */
function weekday(date: string): string {
  return new Intl.DateTimeFormat("en", { weekday: "long", timeZone: "UTC" }).format(new Date(`${date}T00:00:00Z`));
}
