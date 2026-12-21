import { useCallback, useEffect, useReducer, useRef } from "react";
import type { ClientMessage } from "../model/messages";
import { gameReducer, initialGameState } from "../model/state";
import { isServerMessage } from "./validate-message";

const CLOSE_REASONS: Record<number, string> = {
  4404: "This room doesn't exist.",
  4409: "This room is full.",
  4410: "This room has closed.",
};

// A socket that drops for any other reason than the room's own 44xx codes is tried again: a deploy
// replaces the backend's replicas one by one, and the same session cookie rejoins as the same player.
const RETRY_DELAYS_MS = [500, 1000, 2000, 4000];

/** Dev sets the URL, because Next.js doesn't proxy the socket. In production the Ingress serves /ws on the page's own host. */
function socketUrl(code: string): string {
  const base =
    process.env.NEXT_PUBLIC_WS_URL ??
    `${location.protocol === "https:" ? "wss" : "ws"}://${location.host}/ws`;
  return `${base}?room=${encodeURIComponent(code)}`;
}

export function useGameSocket(code: string) {
  const [state, dispatch] = useReducer(gameReducer, initialGameState);
  const socketRef = useRef<WebSocket | null>(null); // mutable, and changing it shouldn't re-render

  useEffect(() => {
    let attempt = 0;
    let retry: ReturnType<typeof setTimeout> | undefined;

    const connect = () => {
      const socket = new WebSocket(socketUrl(code));
      socketRef.current = socket;

      socket.onmessage = (event: MessageEvent<string>) => {
        attempt = 0; // the server answered: the next drop gets the full set of tries again
        let data: unknown;
        try {
          data = JSON.parse(event.data);
        } catch {
          return;
        }
        if (!isServerMessage(data)) {
          console.error("Unexpected message from the server", isServerMessage.errors);
          return;
        }
        dispatch({ type: "server", msg: data, receivedAt: Date.now() }); // data is a ServerMessage here
      };

      socket.onclose = (event) => {
        const delay: number | undefined = event.code < 4000 ? RETRY_DELAYS_MS[attempt] : undefined;
        if (delay !== undefined) {
          attempt++;
          dispatch({ type: "reconnecting" });
          retry = setTimeout(connect, delay);
          return;
        }
        dispatch({ type: "closed", reason: CLOSE_REASONS[event.code] ?? "Disconnected. Reload to rejoin." });
      };
    };

    connect();
    return () => {
      clearTimeout(retry);
      const socket = socketRef.current;
      if (socket) {
        socket.onclose = null; // closing on purpose isn't an error to show
        socket.close();
      }
      socketRef.current = null;
    };
  }, [code]);

  const send = useCallback((message: ClientMessage) => {
    const socket = socketRef.current;
    if (socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message));
  }, []);

  return { state, send };
}