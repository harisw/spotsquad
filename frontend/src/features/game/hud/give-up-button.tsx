import { useRef } from "react";
import styles from "./hud.module.css";

export function GiveUpButton({ onGiveUp }: { onGiveUp: () => void }) {
  const dialogRef = useRef<HTMLDialogElement>(null); // a native modal: it traps focus, and Escape closes it

  return (
    <>
      <button className={`btn ${styles.roundAction}`} onClick={() => dialogRef.current?.showModal()}>
        Give up
      </button>
      <dialog ref={dialogRef} className={styles.confirm} aria-labelledby="give-up-title">
        <h2 id="give-up-title" className={styles.panelTitle}>
          Give up this round?
        </h2>
        <p>It ends for everyone right away, and the answers are shown.</p>
        <div className={styles.confirmActions}>
          <button className="btn" autoFocus onClick={() => dialogRef.current?.close()}>
            Keep looking
          </button>
          <button
            className="btn btn--navy"
            onClick={() => {
              dialogRef.current?.close();
              onGiveUp();
            }}
          >
            Give up
          </button>
        </div>
      </dialog>
    </>
  );
}
