import { useRef } from "react";
import styles from "./hud.module.css";

export function MeaningButton({ name, meaning }: { name: string; meaning: string }) {
  const dialogRef = useRef<HTMLDialogElement>(null);

  return (
    <>
      <button className={styles.meaning} onClick={() => dialogRef.current?.showModal()} aria-label={`Meaning of ${name}`}>
        ?
      </button>
      <dialog ref={dialogRef} className={styles.confirm} aria-label={`Meaning of ${name}`}>
        <h2 className={styles.panelTitle}>Meaning of ({name})</h2>
        <p>{meaning}</p>
        <button className="btn" onClick={() => dialogRef.current?.close()}>
          Close
        </button>
      </dialog>
    </>
  );
}
