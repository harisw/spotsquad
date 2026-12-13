"use client";

import { useEffect, useRef, type MouseEvent } from "react";
import { createSceneRenderer, type SceneRenderer } from "./scene-renderer";
import type { FoundObject, LevelInfo } from "../model/messages";

export type SceneProps = {
  level: LevelInfo;
  found: FoundObject[];
  disabled: boolean;
  onPick: (x: number, y: number) => void;
};

export function SceneView({ level, found, disabled, onPick }: SceneProps) {
  const canvasRef = useRef<HTMLCanvasElement>(null);
  const rendererRef = useRef<SceneRenderer | null>(null);

  // Effect 1: one renderer per image. Cleanup frees GPU memory, which the garbage collector won't do promptly.
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const renderer = createSceneRenderer(canvas); // throws if there's no WebGL2: the nearest error boundary shows it
    rendererRef.current = renderer;

    const image = new Image();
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

  // Effect 2: push the found regions to the GPU whenever they change.
  useEffect(() => {
    rendererRef.current?.setRings(found.map((f) => f.region));
  }, [found]);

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
        maxWidth: 960,
        aspectRatio: `${level.width} / ${level.height}`, // canvas shape = image shape, so UV maps 1:1
        cursor: disabled ? "not-allowed" : "crosshair",
      }}
    />
  );
}

function clamp01(value: number) {
  return Math.min(1, Math.max(0, value));
}
