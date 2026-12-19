# frontend

The browser client: a Next.js 16 app that draws the scene with WebGL2 and shows what the server says. It holds no game rules.
Music and effects are synthesised with Web Audio in `src/features/game/audio/`, so there are no audio files to load.
REST and WebSocket types are generated from the backend's contracts in `src/contracts/`, so never edit those by hand.
To run it, start the backend first, put `NEXT_PUBLIC_WS_URL=ws://localhost:8080/ws` in `.env.local`, then `npm ci` and `npm run dev`.
Open http://localhost:3000. Checks: `npm run typecheck`, `npm run lint`, `npm run build`.
