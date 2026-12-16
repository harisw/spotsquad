import type { Metadata } from "next";
import { GameRoom } from "@/features/game/game-room";

type Props = {
  params: Promise<{ code: string }>;
  searchParams: Promise<{ [key: string]: string | string[] | undefined }>;
};

export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const { code } = await params;
  return { title: `Room ${code.toUpperCase()}`, robots: { index: false } }; // a room is gone within hours
}

export default async function RoomPage({ params, searchParams }: Props) {
  const { code } = await params;
  const { daily } = await searchParams;
  return <GameRoom code={code.toUpperCase()} firstDaily={typeof daily === "string" ? daily : null} />;
}