"use client";

import type { MouseEvent } from "react";
import type { FoundObject, LevelInfo } from "../model/messages";

export type SceneProps = {
  level: LevelInfo;
  found: FoundObject[];
  disabled: boolean;
  onPick: (x: number, y: number) => void;
};

export function SceneView({ level, disabled, onPick }: SceneProps) {
  function handleClick(event: MouseEvent<HTMLImageElement>) {
    if (disabled) return;
    const rect = event.currentTarget.getBoundingClientRect();
    onPick(clamp01((event.clientX - rect.left) / rect.width), clamp01((event.clientY - rect.top) / rect.height));
  }

  return (
    // eslint-disable-next-line @next/next/no-img-element -- replaced by WebGL in Part 7
    <img
      src={level.imageUrl}
      alt="Find the hidden objects"
      width={level.width}
      height={level.height}
      onClick={handleClick}
      style={{ width: "100%", maxWidth: 960, height: "auto", cursor: disabled ? "not-allowed" : "crosshair" }}
    />
  );
}

export function clamp01(value: number) {
  return Math.min(1, Math.max(0, value));
}