import type { DailyOption } from "@/shared/api/dailies";
import styles from "./lobby.module.css";

/** Which puzzle the new room starts with: one of this week's dailies, or null for a random level. */
export function PuzzlePicker({ dailies, selected, onSelect }: {
  dailies: DailyOption[];
  selected: string | null;
  onSelect: (date: string | null) => void;
}) {
  const options = [...dailies, { date: null, name: "Random", hint: "You pick how hard" }];
  return (
    <fieldset className={styles.puzzles}>
      <legend className={styles.label}>Your first puzzle</legend>
      <div className={styles.puzzleOptions}>
        {options.map((option) => (
          <label key={option.date ?? "random"} className={styles.puzzle}>
            <input
              type="radio"
              name="puzzle"
              checked={option.date === selected}
              onChange={() => onSelect(option.date)}
            />
            <span className={styles.puzzleName}>{option.name}</span>
            <span className={styles.puzzleHint}>{option.hint}</span>
          </label>
        ))}
      </div>
    </fieldset>
  );
}
