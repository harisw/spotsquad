"use client";

import { useEffect, useRef, type MouseEvent } from "react";
import { createSceneRenderer, type SceneRenderer } from "./scene-renderer";
import type { Answer, FoundObject, LevelInfo } from "../model/messages";

export type SceneProps = {
  level: LevelInfo;
  found: FoundObject[];
  unfound: readonly Answer[]; // empty until the round is over
  disabled: boolean;
  onPick: (x: number, y: number) => void;
};

export function SceneView({ level, found, unfound, disabled, onPick }: SceneProps) {
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const rendererRef = useRef<SceneRenderer | null>(null);

  // Effect 1: one renderer per image. Cleanup frees GPU memory, which the garbage collector won't do promptly.
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const renderer = createSceneRenderer(canvas); // throws if there's no WebGL2: the nearest error boundary shows it
    rendererRef.current = renderer;

    const image = new Image();
    // Scenes may come from the public R2 bucket, another origin. WebGL refuses a cross-origin
    // picture unless it was fetched with CORS; the bucket's CORS rule allows the game's origin.
    image.crossOrigin = "anonymous";
    image.onload = () => renderer.setImage(image);
    image.src = level.imageUrl;

    const observer = new ResizeObserver(() => renderer.resize());
    observer.observe(canvas);

    return () => {
      observer.disconnect();
      image.onload = null;
      renderer.dispose();
      rendererRef.current = null;
    };
  }, [level.imageUrl]);

  // Effect 2: push the rings to the GPU whenever they change.
  useEffect(() => {
    rendererRef.current?.setRings(
      found.map((f) => f.region),
      unfound.map((a) => a.region),
    );
  }, [found, unfound]);

  function handleClick(event: MouseEvent<HTMLCanvasElement>) {
    const rect = event.currentTarget.getBoundingClientRect();
    const x = clamp01((event.clientX - rect.left) / rect.width);
    const y = clamp01((event.clientY - rect.top) / rect.height);
    if (process.env.NODE_ENV === "development") console.log(`picked x=${x.toFixed(3)} y=${y.toFixed(3)}`);
    if (!disabled) onPick(x, y);
  }

  return (
    <canvas
      ref={canvasRef}
      onClick={handleClick}
      role="img"
      aria-label="Find the hidden objects"
      style={{
        display: "block",
        width: "100%",
        aspectRatio: `${level.width} / ${level.height}`, // canvas shape = image shape, so UV maps 1:1
        cursor: disabled ? "not-allowed" : MAGNIFIER_CURSOR,
      }}
    />
  );
}

// A magnifying glass whose lens centre is the hotspot, so the click lands where the glass looks.
const MAGNIFIER_SVG = `<svg xmlns="http://www.w3.org/2000/svg" width="40" height="40" viewBox="0 0 40 40">
<line x1="23" y1="23" x2="36" y2="36" stroke="#0e213f" stroke-width="7" stroke-linecap="round"/>
<line x1="23" y1="23" x2="36" y2="36" stroke="#bc8764" stroke-width="4" stroke-linecap="round"/>
<circle cx="14" cy="14" r="10" fill="rgba(250,228,194,0.25)" stroke="#0e213f" stroke-width="5"/>
<circle cx="14" cy="14" r="10" fill="none" stroke="#fae4c2" stroke-width="2.5"/>
<circle cx="14" cy="14" r="1.6" fill="#0e213f"/></svg>`;
const MAGNIFIER_CURSOR = `url("data:image/svg+xml,${encodeURIComponent(MAGNIFIER_SVG)}") 14 14, crosshair`;

function clamp01(value: number) {
  return Math.min(1, Math.max(0, value));
}
