import { StartForm } from "@/features/lobby/start-form";
import { SeekField } from "@/features/lobby/seek-field";
import styles from "./page.module.css";

export default async function Home({
  searchParams,
}: {
  searchParams: Promise<{ [key: string]: string | string[] | undefined }>;
}) {
  const { room } = await searchParams;
  return (
    <main className={styles.page}>
      <section className={styles.hero}>
        <div className={styles.copy}>
          <p className={styles.kicker}>Co-op puzzle · 1 to 4 players</p>
          <h1 className={styles.title}>
            <span>Hidden</span> <span>Object</span> <span className={styles.accent}>Co-op</span>
          </h1>
          <p className={styles.lead}>
            One busy picture, one shared list, everyone searching at once. Spot the objects together; click a wrong
            spot and you wait a moment before your next try.
          </p>
          <StartForm joinCode={typeof room === "string" ? room : undefined} />
        </div>
        <SeekField />
      </section>
    </main>
  );
}
