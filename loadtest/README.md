# Load test

`room.js` is a k6 script. One virtual user plays one room: it makes the room, opens four sockets
(`Room.MAX_PLAYERS`), and each player clicks every 2.1 s, just over the 2 s cooldown of a miss.

```bash
k6 run -e ROOMS=10 loadtest/room.js     # against a local backend
```

## Production, 2026-12-22

**About 875 simultaneous rooms (3,500 sockets) ran cleanly. The 2,000-room row was an outage: every backend pod was
OOM-killed.** Memory is the first limit, and CPU is probably the next.

Setup: three backend replicas (768 Mi limit each, `MaxRAMPercentage=60`), Redis, Postgres and Traefik, all on one
server with 6 cores and 12 GB. k6 ran on a rented VM, with `RAMP_S=120` and a 105 s hold. The rows ran one after
another on the same pods.

| `ROOMS` | click p50 | click p99 | failed handshakes | dropped sockets | backend CPU peak, 3 pods | busiest pod, memory |
| ------- | --------- | --------- | ----------------- | --------------- | ------------------------ | ------------------- |
| 100     | 6 ms      | 25 ms     | 0                 | 0               | not captured             | not captured        |
| 500     | 6 ms      | 34 ms     | 0                 | 0               | 2.3 cores                | 605 Mi              |
| 1,000   | 8 ms      | 55 ms     | 0                 | 0               | 3.1 cores                | 746 Mi              |
| 2,000   | 162 ms    | 1.5 s     | 41 %              | all             | ~6 cores                 | OOM-killed          |
| 5,000   | 949 ms    | 2.1 s     | 49 %              | all             | ~6 cores                 | OOM-killed          |

### Insights

- **Memory failed first.** `kubectl describe` shows `OOMKilled` (exit code 137) on all three pods, 10 restarts in
  total. The 2,000 row started with one pod already at 745 of 768 Mi.
- **Replicas didn't help.** They share the load and have the same limit, so they filled up and died almost together.
- **Redis memory wasn't the limit:** it peaked at 27.5 MB of its 200 MB. Its CPU wasn't measured.
- **Rooms in Redis cost more CPU,** roughly 3 to 6 times more per room. See [the comparison](#cpu-in-memory-against-redis).
- **The 5,000 row says little,** because the pods were still recovering from the 2,000 row.

### CPU: in memory against Redis

The day before, one replica with its rooms in memory (ADR-1) played 500 rooms on the same server. Both columns come
from `kubectl top pod`, read about every 10 s.

|                              | In memory, 2026-12-21    | Redis, 2026-12-22           |
| ---------------------------- | ------------------------ | --------------------------- |
| Replicas                     | 1                        | 3                           |
| Rooms at once                | 500                      | ~437 (`ROOMS=500`)          |
| How they started             | all at the same moment   | spread over 120 s           |
| CPU peak                     | 0.77 core                | 2.3 cores                   |
| CPU once everyone was in     | 0.38-0.46 core           | no such phase               |
| Peak, per 100 rooms          | 0.15 core                | 0.53 core                   |

- **Peak against peak, it is 3.4 times more per room.** That flatters Redis: the in-memory peak is the moment 2,000
  sockets connected at once, which the second run never had.
- **Against the in-memory run's steady 0.4 core, it is about 6 times more.** That is unfair to Redis: its peak also
  includes about 4 rooms a second still joining.
- **It isn't only Redis.** The second run also had three JVMs instead of one, broadcasts through pub/sub, and a ping to
  every socket every 5 s. Nothing here separates them.
- **Don't compare the latencies.** The first run's k6 was on a laptop across the internet, the second's on a VM.

### Reading the numbers

- **`ROOMS` isn't the number of rooms at once.** Rooms start over 120 s but play for 105 s, so about
  105 ÷ 120 = 87.5 % of them overlap: 437 of 500, 875 of 1,000. This is calculated, not measured.
- **Latency in the failed rows is understated.** Each click restarts the timer, so no reply slower than 2.1 s is
  ever recorded.
- **Three `duplicate_finds`** appeared in the failed rows. The likely cause is harmless: a socket is registered before
  its player joins, so a reconnecting player can get one find in the snapshot and again as a broadcast.
- **`cooling_down`** counts clicks that arrived inside the cooldown, a sign of latency jitter over 100 ms. It isn't
  a server error.

### The math: what would a 1 Gi limit give?

A projection from two data points, for the busiest pod, because it dies first.

    memory per extra room = (746 - 605) / (875 - 437) = 0.32 Mi

| Pod limit                    | Calculation                | Rooms at once |
| ---------------------------- | -------------------------- | ------------- |
| 768 Mi (now)                 | 875 + (768 - 746) / 0.32   | ~940          |
| 1 Gi, stopping at 90 %       | 875 + (922 - 746) / 0.32   | ~1,425        |
| 1 Gi, absolute limit         | 875 + (1,024 - 746) / 0.32 | ~1,740        |

- **Heap:** `MaxRAMPercentage=45` of 1 Gi keeps today's 461 Mi heap. The space outside the heap grows from 307 to
  563 Mi.
- **Server memory:** 3 × 256 = 768 Mi more, with about 9 GB free.
- **CPU at 1,425 rooms:** about 4 cores if each extra room costs the same as between the two rows, about 5 if CPU
  grows in proportion to rooms. Redis and Traefik share the 6 cores and weren't measured.
- **Losing a pod:** the other two each take 50 % more, so surviving it needs 1,740 / 1.5 = ~1,160 rooms or fewer.
- **What this leaves out:** how fast players join. The 2,000 row crashed about 30 s in, with only about 400-500
  rooms started, on pods still full from the previous row and with rooms arriving twice as fast (17 a second, not 8).

## Next steps

1. **Raise the backend's memory limit to 1 Gi and lower `MaxRAMPercentage` to 45,** in `deploy/k8s/backend.yaml`.
2. **Retest with fresh pods for each row,** about 8 new rooms a second, and a hold longer than the ramp, so that all
   rooms overlap:

   | `ROOMS` | `RAMP_S` | `HOLD_MS` | Question                                                |
   | ------- | -------- | --------- | ------------------------------------------------------- |
   | 875     | 110      | 300000    | Does it match this run, with more headroom?             |
   | 1,150   | 145      | 300000    | Is the level that should survive losing a pod healthy?  |
   | 1,400   | 175      | 300000    | Does the projection hold?                               |

   Stop when a pod passes 922 Mi, a pod restarts, or `ws_errors` isn't zero.
3. **Record the whole server during the run:** `kubectl top node`, and Redis and Traefik next to the backend pods.
4. **Cap the number of rooms,** near 1,150 if the retest confirms it, so that extra players see "server full" instead
   of ending everyone's game.
