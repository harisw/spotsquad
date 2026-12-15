import { ImageResponse } from "next/og";

// The card that chat apps show when someone shares a link, invites included. Made once, at build time.
export const alt = "spotsquad: one busy picture, up to four players";
export const size = { width: 1200, height: 630 };
export const contentType = "image/png";

export default function OpengraphImage() {
  return new ImageResponse(
    (
      <div
        style={{
          width: "100%",
          height: "100%",
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
          padding: "0 90px",
          background: "#fae4c2",
          color: "#0e213f",
        }}
      >
        <div style={{ display: "flex", flexDirection: "column" }}>
          <div style={{ display: "flex", alignItems: "center", fontSize: 112, letterSpacing: -4 }}>
            spot
            <span style={{ marginLeft: 10, padding: "0 24px 12px", borderRadius: 24, background: "#0e213f", color: "#f7f2e8" }}>
              squad
            </span>
          </div>
          <div style={{ marginTop: 34, fontSize: 40 }}>Find hidden objects together.</div>
          <div style={{ marginTop: 8, fontSize: 40 }}>1 to 4 players, no sign-up.</div>
        </div>
        <svg width="340" height="340" viewBox="0 0 64 64">
          <path d="M38 38 L56 56" stroke="#bc8764" strokeWidth="9" strokeLinecap="round" />
          <circle cx="27" cy="27" r="20" fill="#f7f2e8" stroke="#0e213f" strokeWidth="5" />
          <circle cx="27" cy="27" r="7" fill="none" stroke="#f4bf98" strokeWidth="5" />
        </svg>
      </div>
    ),
    size,
  );
}
