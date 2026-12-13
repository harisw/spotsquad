import { StartForm } from "@/features/lobby/start-form";

export default async function Home({
  searchParams,
}: {
  searchParams: Promise<{ [key: string]: string | string[] | undefined }>;
}) {
  const { room } = await searchParams;
  return (
    <main>
      <h1>Hidden Object Co-op</h1>
      <StartForm joinCode={typeof room === "string" ? room : undefined} />
    </main>
  );
}