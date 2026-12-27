import styles from "./how-to-play.module.css";

const STEPS = [
  { title: "Open a room", text: "Pick a nickname, create a room and send the link to up to three friends. Nobody has to sign up." },
  { title: "Search together", text: "Everyone gets the same picture and the same list. When one of you finds an object, it lights up on every screen." },
  { title: "Mind the misses", text: "Click on nothing and you sit out for two seconds. Play cozy with no clock, or race the two-minute time attack. Stuck? You have three hints per level." },
];

export function HowToPlay() {
  return (
    <section className={styles.section} aria-labelledby="how-to-play">
      <h2 id="how-to-play" className={styles.heading}>
        How to play
      </h2>
      <ol className={styles.steps}>
        {STEPS.map((step) => (
          <li key={step.title} className={styles.step}>
            <h3>{step.title}</h3>
            <p>{step.text}</p>
          </li>
        ))}
      </ol>
    </section>
  );
}
