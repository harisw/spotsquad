// Names for the parts of the protocol this feature uses, derived from the generated contracts.
// Type-only: the model stays free of runtime code from outside it.
import type { ServerMessage } from "@/contracts/ServerMessage";
import type { ClientMessage } from "@/contracts/ClientMessage";

export type { ServerMessage, ClientMessage };

export type ServerMessageOf<T extends ServerMessage["type"]> = Extract<ServerMessage, { type: T }>;

export type Snapshot = ServerMessageOf<"snapshot">;
export type Player = Snapshot["players"][number];
export type LevelInfo = ServerMessageOf<"round_started">["level"];
export type FoundObject = ServerMessageOf<"found">["found"];
export type Region = FoundObject["region"];
export type ErrorCode = ServerMessageOf<"error">["code"];
