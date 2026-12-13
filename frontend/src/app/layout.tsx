import type { Metadata, Viewport } from "next";
import { Anybody, Onest } from "next/font/google";
import "./globals.css";

// Anybody is wide and bouncy for headings; Onest is a calm text face beside it.
const anybody = Anybody({
  variable: "--font-anybody",
  subsets: ["latin"],
  axes: ["wdth"],
});

const onest = Onest({
  variable: "--font-onest",
  subsets: ["latin"],
});

export const metadata: Metadata = {
  title: "Hidden Object Co-op",
  description: "A co-op hidden-object game: find every object in one shared picture with up to three friends.",
};

export const viewport: Viewport = {
  themeColor: "#0e213f",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html lang="en" className={`${anybody.variable} ${onest.variable}`}>
      <body>{children}</body>
    </html>
  );
}
