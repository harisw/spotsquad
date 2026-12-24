import { useCallback, useEffect, useReducer, useRef } from "react";
import type { ClientMessage } from "../model/messages";
import { gameReducer, initialGameState } from "../model/state";
import { isServerMessage } from "./validate-message";

const CLOSE_REASONS: Record<number, string> = {
  4404: "This room doesn't exist.",
  4409: "This room is full.",
};

// A socket that drops for any reason but the room's own 44xx codes is opened again: a deploy replaces the
// backend's replicas one by one, and a crashed server takes minutes to come back. The same session cookie
// rejoins as the same player, and the room in Redis is still there.
const RETRY_DELAYS_MS = [500, 1000, 2000, 4000]; // then every RETRY_EVERY_MS
const RETRY_EVERY_MS = 5000;
const GIVE_UP_AFTER_MS = 5 * 60_000;
// The server pings every 5 s. A socket to a server that vanished never closes by itself, so silence is the signal.
const SILENCE_LIMIT_MS = 15_000;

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
    let droppedAt: number | null = null;
    let retry: ReturnType<typeof setTimeout> | undefined;
    let silence: ReturnType<typeof setTimeout> | undefined;

    const connect = () => {
      const socket = new WebSocket(socketUrl(code));
      socketRef.current = socket;
      // Armed before the handshake too: a connection to a dead server can hang without ever opening or closing.
      const expectNextMessage = () => {
        clearTimeout(silence);
        silence = setTimeout(() => giveUpOn(socket), SILENCE_LIMIT_MS);
      };
      expectNextMessage();

      socket.onmessage = (event: MessageEvent<string>) => {
        expectNextMessage();
        attempt = 0; // the server answered: a later drop gets the full set of tries again
        droppedAt = null;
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
        clearTimeout(silence);
        const refusedByRoom = event.code in CLOSE_REASONS;
        if (refusedByRoom) {
          dispatch({ type: "closed", reason: CLOSE_REASONS[event.code] });
          return;
        }
        retryLater();
      };
    };

    // Not socket.close() alone: on a dead connection the browser may wait a long time for the closing handshake.
    const giveUpOn = (socket: WebSocket) => {
      socket.onclose = null;
      socket.onmessage = null;
      socket.close();
      retryLater();
    };

    const retryLater = () => {
      droppedAt ??= Date.now();
      if (Date.now() - droppedAt > GIVE_UP_AFTER_MS) {
        dispatch({ type: "closed", reason: "Disconnected. Reload to rejoin." });
        return;
      }
      const delay = RETRY_DELAYS_MS[attempt] ?? RETRY_EVERY_MS;
      attempt++;
      dispatch({ type: "reconnecting" });
      retry = setTimeout(connect, delay);
    };

    connect();
    return () => {
      clearTimeout(retry);
      clearTimeout(silence);
      const socket = socketRef.current;
      if (socket) {
        socket.onclose = null; // closing on purpose isn't an error to show
        socket.onmessage = null;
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