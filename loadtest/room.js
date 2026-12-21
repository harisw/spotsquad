import http from 'k6/http';
import ws from 'k6/ws';
import { check, fail, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const ORIGIN = __ENV.ORIGIN || 'http://localhost:3000';
// Locally, the sockets of one room can be spread over several backend replicas, e.g.
// WS_BASES=http://localhost:8080,http://localhost:8081. In production the Ingress does that.
const WS_BASES = (__ENV.WS_BASES || BASE).split(',');
const ROOMS = Number(__ENV.ROOMS || 10);
const PLAYERS = 4;
const HOLD_MS = Number(__ENV.HOLD_MS || 105000);
const CLICK_EVERY_MS = Number(__ENV.CLICK_EVERY_MS || 2100);
// A socket the server closes before HOLD_MS is opened again, as the browser does during a rolling deploy.
const MAX_RECONNECTS = Number(__ENV.MAX_RECONNECTS || 3);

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
      vus: ROOMS * PLAYERS,
      iterations: 1,
      maxDuration: '3m',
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

function newPlayer(i) {
  http.cookieJar().clear(BASE);   // each call must start cookie-less, or it renames the previous session
  const res = http.post(`${BASE}/api/session`,
    JSON.stringify({ nickname: `load-${i}` }),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'POST /api/session' } });
  if (res.status !== 200) fail(`session -> ${res.status}: ${res.body}`);
  return { id: res.json('playerId'), sid: res.cookies.JSESSIONID[0].value };
}

function newRoom() {
  const res = http.post(`${BASE}/api/rooms`, null, { tags: { name: 'POST /api/rooms' } });
  if (res.status !== 201) fail(`room -> ${res.status}: ${res.body}`);
  return res.json('code');
}

export function setup() {
  const rooms = [];
  for (let r = 0; r < ROOMS; r++) {
    const host = newPlayer(r * PLAYERS);
    const code = newRoom();
    const players = [host];
    for (let p = 1; p < PLAYERS; p++) players.push(newPlayer(r * PLAYERS + p));
    rooms.push({ code, players });
    console.log(`room ${r + 1}/${ROOMS}: ${code}`);
  }
  return { rooms };
}

export default function (data) {
  const index = Math.floor((__VU - 1) / PLAYERS);
  const room = data.rooms[index % data.rooms.length];
  const me = room.players[(__VU - 1) % PLAYERS];

  const holdUntil = Date.now() + HOLD_MS;
  const seenSlugs = new Set();   // across reconnects: the snapshot repeats the finds so far
  let started = false;           // across reconnects: a host who comes back doesn't start a second round

  for (let attempt = 0; attempt <= MAX_RECONNECTS; attempt++) {
    if (attempt > 0) {
      reconnects.add(1);
      sleep(attempt);           // 1, 2, 3 s, like the browser's backoff
    }
    const base = WS_BASES[(__VU - 1 + attempt) % WS_BASES.length];   // the next replica, as a load balancer would
    const url = `${base.replace(/^http/, 'ws')}/ws?room=${encodeURIComponent(room.code)}`;
    const res = playUntil(url, me, room, holdUntil, seenSlugs, () => started, () => { started = true; });
    check(res, { 'ws handshake 101': (r) => r.status === 101 });
    if (Date.now() >= holdUntil - 1000 || res.status !== 101) break;
  }
}

function playUntil(url, me, room, holdUntil, seenSlugs, alreadyStarted, markStarted) {
  return ws.connect(url, {
    headers: { Cookie: `JSESSIONID=${me.sid}`, Origin: ORIGIN },
  }, (socket) => {
    let isHost = false;
    let clicking = false;
    let pending = null;

    const tick = () => {
      if (!clicking) return;
      pending = Date.now();
      socket.send(JSON.stringify({ type: 'click', x: Math.random(), y: Math.random() }));
      socket.setTimeout(tick, CLICK_EVERY_MS);
    };

    const startClicking = () => {
      if (clicking) return;          // a late joiner can see both a snapshot and the broadcast
      clicking = true;
      tick();
    };

    socket.on('message', (raw) => {
      let msg;
      try { msg = JSON.parse(raw); } catch { return; }

      switch (msg.type) {
        case 'snapshot':
          isHost = msg.hostId === msg.youId;
          for (const found of msg.found) seenSlugs.add(found.slug);
          if (msg.round && !msg.result) {
            startClicking();          // joined after the round began: no round_started is coming
          } else if (isHost && !alreadyStarted()) {
            markStarted();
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
          clicking = false;           // 8 objects rarely fall in 105 s of random clicks
          pending = null;
          break;

        case 'error':
          if (msg.code === 'cooling_down') coolingDown.add(1);
          else wsErrors.add(1);
          pending = null;
          break;
      }
    });

    socket.on('error', (e) => {
      wsErrors.add(1);
      console.error(`ws error on ${room.code}: ${e.error()}`);
    });

    socket.setTimeout(() => {
      clicking = false;
      socket.close();
    }, Math.max(0, holdUntil - Date.now()));
  });
}
