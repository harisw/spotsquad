import type { components } from "@/contracts/openapi";

type DailiesOfWeek = components["schemas"]["DailiesOfWeek"];
export type Daily = components["schemas"]["Daily"];

/** @property daily null when the day has no puzzle */
export type CalendarDay = { date: string; daily: Daily | null; played: boolean };

const DAYS = 7; // today and the six days before it, like DailyWeek.java

/** The days that can be played today, in calendar order: today is the last one. */
export function calendar({ today, dailies }: DailiesOfWeek, played: readonly string[]): CalendarDay[] {
  return Array.from({ length: DAYS }, (_, i) => {
    const date = addDays(today, i - (DAYS - 1));
    return { date, daily: dailies.find((d) => d.date === date) ?? null, played: played.includes(date) };
  });
}

/** The newest puzzle that wasn't played yet. Null when there is none left. */
export function nextDaily({ dailies }: DailiesOfWeek, played: readonly string[]): Daily | null {
  return dailies.find((d) => !played.includes(d.date)) ?? null; // the server sends the newest first
}

/** "korean-village" -> "Korean village" */
export function themeName(slug: string): string {
  return slug.charAt(0).toUpperCase() + slug.slice(1).replaceAll("-", " ");
}

// Dates are read and shown in UTC, so the browser's time zone can't move one to the day before.
export function formatDate(date: string, options: Intl.DateTimeFormatOptions): string {
  return new Intl.DateTimeFormat("en", { ...options, timeZone: "UTC" }).format(toUtc(date));
}

function addDays(date: string, days: number): string {
  const moved = toUtc(date);
  moved.setUTCDate(moved.getUTCDate() + days);
  return moved.toISOString().slice(0, 10);
}

function toUtc(date: string): Date {
  return new Date(`${date}T00:00:00Z`);
}
