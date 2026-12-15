import styles from "./backdrop.module.css";

const HOUSES = [
  { x: 60, width: 130, height: 120, wall: "#f8dcc0", roof: "#f0c9a6" },
  { x: 215, width: 100, height: 165, wall: "#fbeeda", roof: "#f0caa8" },
  { x: 480, width: 150, height: 110, wall: "#fbeeda", roof: "#f0c9a6" },
  { x: 655, width: 105, height: 150, wall: "#f8dcc0", roof: "#f0caa8" },
  { x: 930, width: 120, height: 135, wall: "#fbeeda", roof: "#f0caa8" },
  { x: 1075, width: 145, height: 105, wall: "#f8dcc0", roof: "#f0c9a6" },
  { x: 1285, width: 105, height: 160, wall: "#fbeeda", roof: "#f0c9a6" },
];
const GROUND = 300; // where the houses stand, in the village's own units

/**
 * A little market village behind the lobby. Nearer layers rise further as the page scrolls, which gives depth.
 * Plain SVG and CSS, so it costs no JavaScript. The colours stay pale because text scrolls over them.
 */
export function Backdrop() {
  return (
    <div className={styles.backdrop} aria-hidden="true">
      <span className={styles.sun} />
      <Cloud className={styles.cloudLeft} />
      <Cloud className={styles.cloudRight} />

      <svg className={`${styles.layer} ${styles.hills}`} viewBox="0 0 1440 400" preserveAspectRatio="xMidYMax slice">
        <path d="M0 210 Q180 90 400 190 T800 170 T1180 150 T1440 200 V400 H0Z" fill="#f8e3c4" />
      </svg>

      <svg className={`${styles.layer} ${styles.village}`} viewBox="0 0 1440 400" preserveAspectRatio="xMidYMax slice">
        {HOUSES.map((house) => (
          <House key={house.x} {...house} />
        ))}
        {[25, 400, 845, 1250].map((x) => (
          <g key={x}>
            <path d={`M${x} 310 V250`} stroke="#e3bd9c" strokeWidth="9" />
            <circle cx={x} cy="225" r="36" fill="#dbe3c4" />
            <circle cx={x + 20} cy="246" r="22" fill="#d2dcb8" />
          </g>
        ))}
        <path d="M0 296 Q360 276 720 298 T1440 290 V400 H0Z" fill="#f6d9b8" />
      </svg>

      <svg className={`${styles.layer} ${styles.garden}`} viewBox="0 0 1440 400" preserveAspectRatio="xMidYMax slice">
        <Cat x={390} y={322} />
        <Cat x={1120} y={326} />
        <path d="M0 352 Q90 318 190 344 Q290 312 400 340 Q520 356 640 336 Q760 318 880 344 Q1000 360 1120 342 Q1250 318 1350 346 Q1400 336 1440 344 V400 H0Z" fill="#d6dfbe" />
        {[110, 300, 560, 790, 990, 1300].map((x, i) => (
          <circle key={x} cx={x} cy={366 + (i % 2) * 12} r="6" fill={i % 2 ? "#fffaf0" : "#f4bf98"} />
        ))}
      </svg>
    </div>
  );
}

function Cloud({ className }: { className: string }) {
  return (
    <svg className={`${styles.cloud} ${className}`} viewBox="0 0 200 80">
      <path d="M30 70 a24 24 0 0 1 4-47 a36 36 0 0 1 66-7 a30 30 0 0 1 50 14 a21 21 0 0 1 14 40Z" fill="#fffdf8" />
    </svg>
  );
}

function House({ x, width, height, wall, roof }: (typeof HOUSES)[number]) {
  const top = GROUND - height;
  const middle = x + width / 2;
  return (
    <g>
      <path d={`M${x - 10} ${top + 4} L${middle} ${top - 48} L${x + width + 10} ${top + 4}Z`} fill={roof} strokeLinejoin="round" stroke={roof} strokeWidth="8" />
      <rect x={x} y={top} width={width} height={height + 20} fill={wall} />
      <circle cx={middle} cy={top - 14} r="8" fill="#fffaf0" />
      <rect x={x + 16} y={top + 20} width="24" height="28" rx="12" fill="#fffaf0" />
      <rect x={x + width - 40} y={top + 20} width="24" height="28" rx="12" fill="#fffaf0" />
      <path d={`M${middle - 15} ${GROUND + 5} v-30 a15 15 0 0 1 30 0 v30Z`} fill={roof} />
    </g>
  );
}

/** Peeking over the bushes: something to spot before the game starts. */
function Cat({ x, y }: { x: number; y: number }) {
  return (
    <g transform={`translate(${x} ${y})`}>
      <path d="M-27 -8 L-25 -38 L-7 -25 M27 -8 L25 -38 L7 -25" fill="#e9b68e" stroke="#e9b68e" strokeWidth="5" strokeLinejoin="round" />
      <ellipse cx="0" cy="0" rx="32" ry="28" fill="#e9b68e" />
      <g className={styles.eyes} fill="#0e213f">
        <circle cx="-12" cy="-4" r="4" />
        <circle cx="12" cy="-4" r="4" />
      </g>
      <path d="M-4 4 H4 L0 8Z" fill="#8f5f40" />
    </g>
  );
}
