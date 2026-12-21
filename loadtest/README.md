# Load test

k6, 4 players per room (`Room.MAX_PLAYERS`), legal click rate (one per 2.1 s per player,
because a miss starts a 2 s cooldown). Run against a laptop with the generator on the
same machine, so these are relative numbers, not production capacity.

    k6 run -e ROOMS=10 loadtest/room.js

| Rooms | Sockets | click p50 | click p90 | click p99 | click max | connect p99 | ws errors | cooling down | dup finds | heap peak |
| ----- | ------- | --------- | --------- | --------- | --------- | ----------- | --------- | ------------ | --------- | --------- |
| 10    | 40      | 1 ms      | 2 ms      | 44 ms     | 47 ms     | 182 ms      | 0         | 0            | 0         | 116 MB    |
| 40    | 160     | 1 ms      | 1 ms      | 38 ms     | 115 ms    | 236 ms      | 0         | 6            | 0         | 144 MB    |
| 100   | 400     | 1 ms      | 1 ms      | 6 ms      | 86 ms     | 684 ms      | 0         | 0            | 0         | 227 MB    |
| 300   | 1,200   | 1 ms      | 1 ms      | 52 ms     | 961 ms    | 1.15 s      | 0         | 0            | 0         | 270 MB    |
| 500   | 2,000   | 1 ms      | 2 ms      | 134 ms    | 907 ms    | 6.1 s       | 0         | 240          | 0         | 377 MB    |

Every run passed every threshold: 100% handshakes, 0 HTTP failures, 0 `ws_errors`, and
no duplicate finds. *Connect p99* is k6's `ws_connecting`: all sockets of a run open at
the same moment, so it measures a connection storm, not one player joining.

CPU over the 300- and 500-room runs (CPU seconds ÷ wall time, 16 hardware threads):

| Rooms | k6     | backend JVM |
| ----- | ------ | ----------- |
| 300   | 0.4 core | 0.6 core  |
| 500   | 1.1 cores | 0.9 core |

Method: backend restarted (`./gradlew bootRun`) before each row; 105 s window, which
includes JVM warmup; heap sampled every 2 s with `jcmd <pid> GC.heap_info` (JDK 25's
`jcmd`), peak *used* including garbage; fixture level `city-market` (8 objects),
difficulty 2, COZY. Machine: AMD Ryzen 7 5800H (8 cores / 16 threads), 16 GB RAM,
Windows 11, k6 v2.4.0 on the same machine. Commit 298d909, run 2026-12-21.

Findings:

- **Up to 300 rooms (1,200 sockets, ~570 clicks/s) there is no knee.** The median stays
  at 1 ms. p99 moves between 6 and 52 ms without a trend, because the slow samples are
  JVM warmup and the connection storm in the first seconds.
- **500 rooms (2,000 sockets, ~950 clicks/s) is the first sign of a knee.** The median and
  p90 still don't move, but p99 more than doubles to 134 ms, `cooling_down` jumps from 0
  to 240, and the slowest handshakes take 6 s. Neither process is anywhere near the
  machine's CPU, so this is latency *spikes*, not throughput. The most likely cause is
  the 2,000-socket connection storm overlapping the first clicks of the rooms that
  started early. Generator and server share one machine, so this run can't tell which
  side the spikes come from.
- **Heap grows slowly**, from about 116 MB at 10 rooms to 377 MB at 500, about 0.5 MB
  per extra room including garbage. At 500 rooms it would fit under the production
  pod's ~576 MB heap, but with little room left for the sessions that pile up.
- **`cooling_down` is the test getting in its own way, not a server error.** See below.

### What `cooling_down` means here

A miss puts the player on a 2 s cooldown, counted from the moment the **server**
handles the miss. The script sends the next click 2.1 s after it **sent** the previous
one, a margin of 100 ms. If the miss sat in a queue for over 100 ms longer than the next
click does, the next click arrives while the cooldown is still running, and the server
answers `cooling_down`. So the counter counts **latency jitter above 100 ms**, and the
cooldown rule itself works as intended. The 240 at 500 rooms are about 0.24 % of ~99,000
clicks.

A real browser never sees it: the frontend starts its own cooldown timer when the
`miss` *arrives*, which is always later than the server started its timer.

Not measured: browser rendering, real network latency, and Postgres contention beyond
the one query per round start.

## Two replicas on Redis (ADR-16)

Same laptop, commit after `feat(game): move rooms to Redis`, run 2026-12-21. Two backend JVMs (8080, 8081) on one
Redis 8 in Docker Desktop. `WS_BASES` sends each room's four sockets to both replicas, so every find crosses
pub/sub.

```bash
k6 run -e ROOMS=40 -e WS_BASES=http://localhost:8080,http://localhost:8081 loadtest/room.js
```

| Run | Rooms | click p50 / p90 / p99 / max | connect p99 | ws errors | reconnects | dup finds |
|---|---|---|---|---|---|---|
| in memory, one JVM (above) | 40 | 1 / 1 / 38 / 115 ms | 236 ms | 0 | – | 0 |
| Redis, two replicas | 40 | 5 / 15 / 156 / 361 ms | 670 ms | 0 | 0 | 0 |
| Redis, one replica killed at 30 s | 10 | 5 / 13 / 24 / 32 ms | – | 20 | 20 | 0 |

- **Every click now costs a few Redis round trips** (load, compare-and-set, publish), so the median went from 1 to
  5 ms. Part of that is Docker Desktop's port forwarding on Windows; in the cluster it is one hop to the Redis pod.
  Still far below the 1 s threshold.
- **A crash loses no game.** The killed replica's 20 sockets errored (the 20 `ws_errors`, which fail the
  threshold on purpose) and reconnected to the other replica, which sent a snapshot and play went on. 25 s after
  the kill, the survivor logged `Replica replica-a stopped without leaving` and left for its players.
- **Still exactly one credit per object** across replicas: `duplicate_finds` stayed at zero (absent from the
  summary).
- `round_over` stayed at zero too: random clicks rarely find all 8 objects in 105 s.
- Since `room.js` moved to `k6/websockets` (one VU per room), a crashed replica no longer raises socket errors:
  it shows only in `reconnects`, so watch that counter in a crash test, not `ws_errors`.

