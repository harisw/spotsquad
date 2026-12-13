import Ajv from "ajv";
import serverMessageSchema from "@/contracts/ServerMessage.json";
import type { ServerMessage } from "@/contracts/ServerMessage";
import type { ClientMessage } from "@/contracts/ClientMessage";

export type { ServerMessage, ClientMessage };

export type ServerMessageOf<T extends ServerMessage["type"]> = Extract<ServerMessage, { type: T}>;

export type Snapshot = ServerMessageOf<"snapshot">;
export type Player = Snapshot["players"][number];
export type LevelInfo = ServerMessageOf<"round_started">["level"];
export type FoundObject = ServerMessageOf<"found">["found"];
export type Region = FoundObject["region"];


const ajv = new Ajv({ allowUnionTypes: true });
export const isServerMessage = ajv.compile<ServerMessage>(serverMessageSchema);