import type { Metadata } from "next";
import { GameRoom } from "@/features/game/game-room";

type Props = {
  params: Promise<{ code: string }>;
};

export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const { code } = await params;
  return { title: `Room ${code.toUpperCase()}`, robots: { index: false } }; // a room is gone within hours
}

export default async function RoomPage({ params }: Props) {
  const { code } = await params;
  return <GameRoom code={code.toUpperCase()} />;
}