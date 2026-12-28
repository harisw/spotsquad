import createClient from "openapi-fetch";
import type { paths } from "@/contracts/openapi";

/** Every path, request body and response type comes from the backend's OpenAPI document. */
export const api = createClient<paths>({ baseUrl: "" }); // same origin: the dev rewrite (next.config.ts) or the Ingress sends /api to Spring

/** Returns the 2xx body, or throws with the server's ProblemDetail message. */
export async function unwrap<T>(request: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<T> {
  const { data, error, response } = await request;
  if (data === undefined) {
    throw new Error(problemMessage(error) ?? `Request failed with status ${response.status}`);
  }
  return data;
}

/** Reads `detail` or `title` from an RFC 9457 ProblemDetail body, if there is one. */
export function problemMessage(error: unknown): string | undefined {
  if (typeof error !== "object" || error === null) return undefined;
  const { detail, title } = error as { detail?: unknown; title?: unknown };
  if (typeof detail === "string") return detail;
  if (typeof title === "string") return title;
  return undefined;
}