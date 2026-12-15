import { DIFFICULTIES, MODES, type RoundSettings } from "../model/settings";
import styles from "./hud.module.css";

/** The host's choices for the next round. Native radios: arrow keys and screen readers work for free. */
export function SettingsPicker({ settings, onChange }: {
  settings: RoundSettings;
  onChange: (settings: RoundSettings) => void;
}) {
  return (
    <div className={styles.settings}>
      <Choice
        legend="Difficulty"
        name="difficulty"
        options={DIFFICULTIES}
        selected={settings.difficulty}
        onSelect={(difficulty) => onChange({ ...settings, difficulty })}
      />
      <Choice
        legend="Mode"
        name="mode"
        options={MODES}
        selected={settings.mode}
        onSelect={(mode) => onChange({ ...settings, mode })}
      />
    </div>
  );
}

function Choice<T extends string | number>({ legend, name, options, selected, onSelect }: {
  legend: string;
  name: string;
  options: readonly { value: T; name: string; hint: string }[];
  selected: NoInfer<T> | number;
  onSelect: (value: T) => void;
}) {
  return (
    <fieldset className={styles.choice}>
      <legend>{legend}</legend>
      <div className={styles.options}>
        {options.map((option) => (
          <label key={option.value} className={styles.option}>
            <input
              type="radio"
              name={name}
              checked={option.value === selected}
              onChange={() => onSelect(option.value)}
            />
            <span className={styles.optionName}>{option.name}</span>
            <span className={styles.optionHint}>{option.hint}</span>
          </label>
        ))}
      </div>
    </fieldset>
  );
}
