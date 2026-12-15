import type { Metadata } from "next";
import { Backdrop } from "@/features/lobby/backdrop";
import { HowToPlay } from "@/features/lobby/how-to-play";
import { StartForm } from "@/features/lobby/start-form";
import { SeekField } from "@/features/lobby/seek-field";
import { SITE } from "@/shared/site";
import styles from "./page.module.css";

// Invite links (/?room=CODE) are the same page, so they all point search engines here.
export const metadata: Metadata = { alternates: { canonical: "/" } };

const STRUCTURED_DATA = {
  "@context": "https://schema.org",
  "@type": "VideoGame",
  name: SITE.name,
  url: SITE.url,
  description: SITE.description,
  genre: ["Hidden object", "Puzzle"],
  playMode: ["SinglePlayer", "CoOp"],
  numberOfPlayers: { "@type": "QuantitativeValue", minValue: 1, maxValue: 4 },
  gamePlatform: "Web browser",
  isAccessibleForFree: true,
};

export default async function Home({
  searchParams,
}: {
  searchParams: Promise<{ [key: string]: string | string[] | undefined }>;
}) {
  const { room } = await searchParams;
  return (
    <main className={styles.page}>
      <script type="application/ld+json" dangerouslySetInnerHTML={{ __html: JSON.stringify(STRUCTURED_DATA) }} />
      <Backdrop />
      <section className={styles.hero}>
        <div className={styles.copy}>
          <p className={styles.kicker}>Co-op hidden object game · 1 to 4 players</p>
          <h1 className={styles.title}>
            <span>spot</span>
            <span className={styles.accent}>squad</span>
          </h1>
          <p className={styles.lead}>
            One busy picture, one shared list, everyone searching at once. Spot the objects together; click a wrong
            spot and you wait a moment before your next try.
          </p>
          <StartForm joinCode={typeof room === "string" ? room : undefined} />
        </div>
        <SeekField />
      </section>
      <HowToPlay />
    </main>
  );
}
