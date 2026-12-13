import Ajv from "ajv";
import serverMessageSchema from "@/contracts/ServerMessage.json";
import type { ServerMessage } from "../model/messages";

// Checks each incoming frame against the same JSON Schema the backend generated, so a
// protocol mismatch shows up as a logged error instead of a confusing render.
const ajv = new Ajv({ allowUnionTypes: true });
export const isServerMessage = ajv.compile<ServerMessage>(serverMessageSchema);
