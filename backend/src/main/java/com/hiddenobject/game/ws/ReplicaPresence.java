package com.hiddenobject.game.ws;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;

import java.io.IOException;
import java.time.Duration;
import java.util.Set;

/**
 * A room counts its players' sockets, on every replica (ADR-11). A replica that stops must give its sockets back,
 * or their players stay "online" forever: the room never expires and its host never changes.
 * <ul>
 *   <li>Stopping normally (a deploy), it leaves for each of its sockets itself, before Redis goes away.</li>
 *   <li>Crashing (an OOM kill, a lost server), it can't. Its heartbeat stops, and another replica leaves for it,
 *   from the record of its sockets that {@link RoomConnections} keeps in Redis.</li>
 * </ul>
 */
@Component
@ConditionalOnWebApplication // the level import has no sockets
class ReplicaPresence implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(ReplicaPresence.class);
    private static final String REPLICAS = "spotsquad:replicas";
    private static final Duration ALIVE_FOR = Duration.ofSeconds(15); // three missed heartbeats

    private final StringRedisTemplate redis;
    private final RoomConnections connections;
    private final GameSocketHandler handler;
    private volatile boolean running;

    ReplicaPresence(StringRedisTemplate redis, RoomConnections connections, GameSocketHandler handler) {
        this.redis = redis;
        this.connections = connections;
        this.handler = handler;
    }

    @Scheduled(fixedDelay = 5_000)
    void heartbeat() {
        redis.opsForValue().set(aliveKey(connections.replicaId()), "1", ALIVE_FOR);
        redis.opsForSet().add(REPLICAS, connections.replicaId());
    }

    @Scheduled(initialDelay = 30_000, fixedDelay = 30_000)
    void leaveForDeadReplicas() {
        Set<String> replicas = redis.opsForSet().members(REPLICAS);
        if (replicas == null) return;
        for (String replica : replicas) {
            if (replica.equals(connections.replicaId()) || Boolean.TRUE.equals(redis.hasKey(aliveKey(replica)))) continue;
            // Every replica runs this. The first one to claim the dead replica cleans up after it; the rest skip it.
            Boolean claimed = redis.opsForValue().setIfAbsent("spotsquad:cleanup:" + replica, connections.replicaId(),
                    Duration.ofMinutes(1));
            if (!Boolean.TRUE.equals(claimed)) continue;
            var sockets = redis.opsForHash().entries(RoomConnections.socketsKey(replica));
            log.warn("Replica {} stopped without leaving: leaving for its {} sockets", replica, sockets.size());
            for (Object socket : sockets.values()) {
                String[] roomAndPlayer = ((String) socket).split("\\|", 2);
                handler.leave(roomAndPlayer[0], roomAndPlayer[1]);
            }
            redis.delete(RoomConnections.socketsKey(replica));
            redis.opsForSet().remove(REPLICAS, replica);
        }
    }

    @Override
    public void start() {
        running = true;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /**
     * Stopped after the web server (its phases are near Integer.MAX_VALUE, and higher phases stop first) and before
     * the Redis connection factory (phase 0): the sockets are closed, and Redis can still record that they left.
     */
    @Override
    public int getPhase() {
        return 1;
    }

    @Override
    public void stop() {
        leaveEverything();
        running = false;
    }

    private void leaveEverything() {
        for (RoomConnections.Connection connection : connections.all()) {
            connections.unregister(connection.sessionId()).ifPresent(left -> {
                handler.leave(left.roomCode(), left.player().id());
                try {
                    left.out().close(CloseStatus.SERVICE_RESTARTED); // the browser reconnects to another replica
                } catch (IOException e) {
                    log.debug("Socket of {} was already closed", left.player().id());
                }
            });
        }
        redis.delete(aliveKey(connections.replicaId()));
        redis.opsForSet().remove(REPLICAS, connections.replicaId());
    }

    private static String aliveKey(String replica) {
        return "spotsquad:replica:" + replica + ":alive";
    }
}
