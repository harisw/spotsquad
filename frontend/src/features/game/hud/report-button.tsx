import { useRef, useState, type FormEvent } from "react";
import { reportLevel } from "@/shared/api/reports";
import styles from "./hud.module.css";

const MAX_REASON_LENGTH = 500; // like LevelController.java

export function ReportButton({ levelId }: { levelId: number }) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const [status, setStatus] = useState<"writing" | "sending" | "sent">("writing");
  const [error, setError] = useState<string | null>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const reason = String(new FormData(event.currentTarget).get("reason"));
    setStatus("sending");
    setError(null);
    try {
      await reportLevel(levelId, reason);
      setStatus("sent");
      dialogRef.current?.close();
    } catch (e) {
      setError(e instanceof Error ? e.message : "Something went wrong");
      setStatus("writing");
    }
  }

  if (status === "sent") {
    return (
      <p className={styles.reported} role="status">
        Thanks, we&apos;ll look at this level.
      </p>
    );
  }
  return (
    <>
      <button className={styles.browse} onClick={() => dialogRef.current?.showModal()}>
        Report this level
      </button>
      <dialog ref={dialogRef} className={styles.confirm} aria-labelledby="report-title">
        <form onSubmit={handleSubmit}>
          <h2 id="report-title" className={styles.panelTitle}>
            Report this level
          </h2>
          <label className={styles.reason}>
            What&apos;s wrong with it?
            <textarea
              name="reason"
              rows={4}
              maxLength={MAX_REASON_LENGTH}
              placeholder="e.g. There are two brooms, and only one counts"
              required
            />
          </label>
          {error && <p role="alert">{error}</p>}
          <div className={styles.confirmActions}>
            <button className="btn btn--navy" type="submit" disabled={status === "sending"}>
              {status === "sending" ? "Sending…" : "Send report"}
            </button>
            <button className="btn" type="button" onClick={() => dialogRef.current?.close()}>
              Cancel
            </button>
          </div>
        </form>
      </dialog>
    </>
  );
}
