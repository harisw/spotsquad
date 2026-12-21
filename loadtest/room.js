import http from 'k6/http';
import { WebSocket } from 'k6/websockets';
import { check, fail, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

// One virtual user plays one whole room: it makes the host, the room and three guests, then holds their four
// sockets on k6's event loop. With one VU per player instead, every VU needed every room's code from setup(), and
// k6 gives each VU its own copy of that, so memory grew with rooms × players. A room made just before it plays
// also can't expire while it waits for its players (Room.EMPTY_ROOM_TTL is 2 minutes).

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const ORIGIN = __ENV.ORIGIN || 'http://localhost:3000';
// Locally, the sockets of one room can be spread over several backend replicas, e.g.
// WS_BASES=http://localhost:8080,http://localhost:8081. In production the Ingress does that.
const WS_BASES = (__ENV.WS_BASES || BASE).split(',');
const ROOMS = Number(__ENV.ROOMS || 10);
const PLAYERS = 4;
// Each room starts at a random moment within RAMP_S seconds, as real rooms do, instead of all at once.
const RAMP_S = Number(__ENV.RAMP_S || 0);
const HOLD_MS = Number(__ENV.HOLD_MS || 105000);
const CLICK_EVERY_MS = Number(__ENV.CLICK_EVERY_MS || 2100);
// A socket the server drops before HOLD_MS is opened again, as the browser does during a rolling deploy.
const MAX_RECONNECTS = Number(__ENV.MAX_RECONNECTS || 3);
const PING = '{"type":"ping"}';   // every 5 s on every socket: compared as text, it costs no JSON.parse

const clickRtt = new Trend('click_rtt', true);
const wsErrors = new Counter('ws_errors');
const coolingDown = new Counter('cooling_down');
const duplicateFinds = new Counter('duplicate_finds');
const reconnects = new Counter('reconnects');
const roundsOver = new Counter('round_over');   // counted by the host only: one per room that found all 8

export const options = {
  scenarios: {
    rooms: {
      executor: 'per-vu-iterations',
      vus: ROOMS,
      iterations: 1,
      maxDuration: `${RAMP_S + Math.ceil(HOLD_MS / 1000) + 75}s`,
    },
  },
  thresholds: {
    checks: ['rate>0.99'],
    http_req_failed: ['rate<0.01'],
    click_rtt: ['p(99)<1000'],
    ws_errors: ['count<10'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(99)', 'max'],
};

function newPlayer(nickname) {
  http.cookieJar().clear(BASE);   // each call must start cookie-less, or it renames the previous session
  const res = http.post(`${BASE}/api/session`,
    JSON.stringify({ nickname }),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'POST /api/session' } });
  if (res.status !== 200) fail(`session -> ${res.status}: ${res.body}`);
  return { id: res.json('playerId'), sid: res.cookies.JSESSIONID[0].value };
}

function newRoom() {
  const res = http.post(`${BASE}/api/rooms`, null, { tags: { name: 'POST /api/rooms' } });
  if (res.status !== 201) fail(`room -> ${res.status}: ${res.body}`);
  return res.json('code');
}

export default function () {
  sleep(Math.random() * RAMP_S);

  const host = newPlayer(`load-${__VU}-0`);
  const code = newRoom();   // made with the session the cookie jar holds: the first player's
  const players = [host];
  for (let p = 1; p < PLAYERS; p++) players.push(newPlayer(`load-${__VU}-${p}`));
  http.cookieJar().clear(BASE);   // the sockets send their own cookie; the jar's would be a second one

  const room = { code, holdUntil: Date.now() + HOLD_MS, started: false };
  players.forEach((me, p) => play(room, me, p));
}

// One player's socket for the whole hold, reopened when the server drops it.
function play(room, me, index) {
  const seenSlugs = new Set();   // across reconnects: the snapshot repeats the finds so far
  let attempt = 0;

  const connect = () => {
    const base = WS_BASES[(index + attempt) % WS_BASES.length];   // the next replica, as a load balancer would
    const url = `${base.replace(/^http/, 'ws')}/ws?room=${encodeURIComponent(room.code)}`;
    const socket = new WebSocket(url, null, {
      headers: { Cookie: `JSESSIONID=${me.sid}`, Origin: ORIGIN },
    });
    let opened = false;
    let isHost = false;          // the server makes whoever connects first the host, not the room's maker
    let clicking = false;
    let pending = null;
    let clickTimer = null;
    const stopClicking = () => {
      clicking = false;
      clearTimeout(clickTimer);
    };
    // k6 may end the iteration once every socket is closed, before their close handlers run: so the timers are
    // cleared before closing, and the handshake is checked when it opens or fails, not on close.
    const holdTimer = setTimeout(() => {
      stopClicking();
      socket.close();
    }, Math.max(0, room.holdUntil - Date.now()));
    let handshakeChecked = false;
    const checkHandshake = (ok) => {
      if (handshakeChecked) return;
      handshakeChecked = true;
      check(ok, { 'ws handshake 101': (o) => o });
    };

    const tick = () => {
      if (!clicking) return;
      pending = Date.now();
      socket.send(JSON.stringify({ type: 'click', x: Math.random(), y: Math.random() }));
      clickTimer = setTimeout(tick, CLICK_EVERY_MS);
    };

    const startClicking = () => {
      if (clicking) return;          // a late joiner can see both a snapshot and the broadcast
      clicking = true;
      tick();
    };

    socket.onopen = () => {
      opened = true;
      checkHandshake(true);
    };

    socket.onmessage = (event) => {
      if (event.data === PING) return;
      let msg;
      try { msg = JSON.parse(event.data); } catch { return; }

      switch (msg.type) {
        case 'snapshot':
          isHost = msg.hostId === msg.youId;
          for (const found of msg.found) seenSlugs.add(found.slug);
          if (msg.round && !msg.result) {
            startClicking();          // joined after the round began: no round_started is coming
          } else if (isHost && !room.started) {
            room.started = true;      // across reconnects: a host who comes back doesn't start a second round
            socket.send(JSON.stringify({ type: 'start', difficulty: 2, mode: 'COZY' }));
          }
          break;

        case 'round_started':
          startClicking();
          break;

        case 'miss':
          if (pending !== null) { clickRtt.add(Date.now() - pending); pending = null; }
          break;

        case 'found':
          if (pending !== null && msg.found.by === me.id) {
            clickRtt.add(Date.now() - pending);
            pending = null;
          }
          if (seenSlugs.has(msg.found.slug)) duplicateFinds.add(1);
          seenSlugs.add(msg.found.slug);
          break;

        case 'round_over':
          if (isHost) roundsOver.add(1);
          stopClicking();             // 8 objects rarely fall in 105 s of random clicks
          pending = null;
          break;

        case 'error':
          if (msg.code === 'cooling_down') coolingDown.add(1);
          else wsErrors.add(1);
          pending = null;
          break;
      }
    };

    socket.onerror = (event) => {
      wsErrors.add(1);
      checkHandshake(false);          // no-op once it opened
      console.error(`ws error on ${room.code}: ${event.error}`);
    };

    socket.onclose = (event) => {
      stopClicking();
      clearTimeout(holdTimer);
      checkHandshake(false);          // closed before it ever opened
      // Like the browser: retry a dropped socket, but not a refused handshake or a close code of 4000 and up
      // (4404 no such room, 4409 room full), which say that retrying won't help.
      const giveUp = !opened || event.code >= 4000 || attempt >= MAX_RECONNECTS
        || Date.now() >= room.holdUntil - 1000;
      if (giveUp) return;
      attempt++;
      reconnects.add(1);
      setTimeout(connect, attempt * 1000);   // 1, 2, 3 s, like the browser's backoff
    };
  };

  connect();
}
