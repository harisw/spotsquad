import { useState } from "react";
import type { Dailies } from "@/shared/api/dailies";
import { difficultyName } from "@/shared/difficulty";
import { calendar, formatDate, nextDaily, themeName, type CalendarDay } from "../model/dailies";
import styles from "./hud.module.css";

/** The newest puzzle first. Once it's played, or on request, the calendar of the week. */
export function DailyPicker({ dailies, played, selected, onSelect }: {
  dailies: Dailies;
  played: readonly string[];
  selected: string | null;
  onSelect: (date: string) => void;
}) {
  const [browsing, setBrowsing] = useState(false);

  if (dailies.status === "loading") return <p className={styles.dailyNote}>Looking for today&apos;s puzzle…</p>;
  if (dailies.status === "failed") {
    return <p className={styles.dailyNote}>The daily puzzles didn&apos;t load. You can still play a random level.</p>;
  }
  const { week } = dailies;
  const newest = week.dailies.at(0);
  if (!newest) {
    return <p className={styles.dailyNote}>There&apos;s no daily puzzle yet. Come back tomorrow, or play a random level.</p>;
  }

  const next = nextDaily(week, played);
  if (next === newest && !browsing) {
    return (
      <div className={styles.daily}>
        <div className={styles.newest}>
          <p>{newest.date === week.today ? "Today's puzzle" : `Newest puzzle, ${formatDate(newest.date, { weekday: "long" })}`}</p>
          <p className={styles.newestTheme}>{themeName(newest.theme)}</p>
          <p>{difficultyName(newest.difficulty)}</p>
        </div>
        {week.dailies.length > 1 && (
          <button type="button" className={styles.browse} onClick={() => setBrowsing(true)}>
            Pick another day
          </button>
        )}
      </div>
    );
  }
  return (
    <div className={styles.daily}>
      {next === null && (
        <p className={styles.dailyNote} role="status">
          <strong>You&apos;ve played every daily puzzle.</strong> Come back tomorrow for a new one, or play a random level.
        </p>
      )}
      <fieldset className={styles.choice}>
        <legend>Pick a day</legend>
        <div className={styles.calendar}>
          {calendar(week, played).map((day) => (
            <Day key={day.date} day={day} today={week.today} selected={day.date === selected} onSelect={onSelect} />
          ))}
        </div>
      </fieldset>
    </div>
  );
}

function Day({ day: { date, daily, played }, today, selected, onSelect }: {
  day: CalendarDay;
  today: string;
  selected: boolean;
  onSelect: (date: string) => void;
}) {
  return (
    <label className={`${styles.option} ${styles.day}`} data-empty={!daily || undefined}>
      <input type="radio" name="day" checked={selected} disabled={!daily} onChange={() => onSelect(date)} />
      <span className={styles.optionHint}>{date === today ? "Today" : formatDate(date, { weekday: "short" })}</span>
      <span className={styles.dayNumber}>{formatDate(date, { day: "numeric" })}</span>
      <span className={styles.dayTheme}>{daily ? themeName(daily.theme) : "No puzzle"}</span>
      {daily && <span className={styles.optionHint}>{played ? "✓ Played" : difficultyName(daily.difficulty)}</span>}
    </label>
  );
}
