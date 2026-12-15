import type { Metadata, Viewport } from "next";
import { Anybody, Onest } from "next/font/google";
import { SITE } from "@/shared/site";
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
  metadataBase: new URL(SITE.url),
  applicationName: SITE.name,
  title: { default: SITE.title, template: `%s | ${SITE.name}` },
  description: SITE.description,
  openGraph: { type: "website", siteName: SITE.name, locale: "en_US" }, // title and description come from the page
  twitter: { card: "summary_large_image" },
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
