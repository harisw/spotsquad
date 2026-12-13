import { useCallback, useEffect, useReducer, useRef } from "react";
import type { ClientMessage } from "../model/messages";
import { gameReducer, initialGameState } from "../model/state";
import { isServerMessage } from "./validate-message";

const CLOSE_REASONS: Record<number, string> = {
  4404: "This room doesn't exist.",
  4409: "This room is full.",
  4410: "This room has closed.",
};

export function useGameSocket(code: string) {
  const [state, dispatch] = useReducer(gameReducer, initialGameState);
  const socketRef = useRef<WebSocket | null>(null); // mutable, and changing it shouldn't re-render

  useEffect(() => {
    const socket = new WebSocket(`${process.env.NEXT_PUBLIC_WS_URL}?room=${encodeURIComponent(code)}`);
    socketRef.current = socket;

    socket.onmessage = (event: MessageEvent<string>) => {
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
      dispatch({ type: "closed", reason: CLOSE_REASONS[event.code] ?? "Disconnected. Reload to rejoin." });
    };

    return () => {
      socket.onclose = null; // closing on purpose isn't an error to show
      socket.close();
      socketRef.current = null;
    };
  }, [code]);

  const send = useCallback((message: ClientMessage) => {
    const socket = socketRef.current;
    if (socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message));
  }, []);

  return { state, send };
}