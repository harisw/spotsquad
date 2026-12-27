import { api, problemMessage } from "./client";

export async function reportLevel(levelId: number, reason: string): Promise<void> {
  const { error, response } = await api.POST("/api/levels/{levelId}/reports", {
    params: { path: { levelId } },
    body: { reason },
  });
  if (!response.ok) throw new Error(problemMessage(error) ?? `Request failed with status ${response.status}`);
}
