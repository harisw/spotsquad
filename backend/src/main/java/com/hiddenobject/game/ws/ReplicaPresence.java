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
import java.util.Map;

/**
 * Players must not stay online after their replica stops. On a normal stop it leaves for its own sockets; after a
 * crash its heartbeat stops, and another replica leaves for them (ADR-16).
 */
@Component
@ConditionalOnWebApplication
class ReplicaPresence implements SmartLifecycle {
    private static final Logger log = LoggerFactory.getLogger(ReplicaPresence.class);
    private static final String REPLICAS = "spotsquad:replicas";
    private static final Duration ALIVE_FOR = Duration.ofSeconds(15);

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
        boolean wasNotListed = redis.opsForSet().add(REPLICAS, connections.replicaId()) == 1;
        // Another replica took this one for dead and left for its players, so they have to join again.
        if (wasNotListed) connections.all().forEach(this::close);
    }

    @Scheduled(initialDelay = 30_000, fixedDelay = 30_000)
    void leaveForDeadReplicas() {
        for (String replica : redis.opsForSet().members(REPLICAS)) {
            if (replica.equals(connections.replicaId()) || Boolean.TRUE.equals(redis.hasKey(aliveKey(replica)))) continue;
            Boolean claimed = redis.opsForValue().setIfAbsent("spotsquad:cleanup:" + replica, connections.replicaId(),
                    Duration.ofMinutes(1));
            if (!Boolean.TRUE.equals(claimed)) continue;
            String socketsKey = RoomConnections.socketsKey(replica);
            Map<String, String> sockets = redis.<String, String>opsForHash().entries(socketsKey);
            log.warn("Replica {} stopped without leaving: leaving for its {} sockets", replica, sockets.size());
            sockets.forEach((sessionId, socket) -> {
                String[] roomAndPlayer = socket.split("\\|", 2);
                handler.leave(roomAndPlayer[0], roomAndPlayer[1]);
                redis.opsForHash().delete(socketsKey, sessionId);
            });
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

    /** Higher phases stop first: this must stop after the web server and before the Redis connection (phase 0). */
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
            connections.unregister(connection.sessionId())
                    .ifPresent(left -> handler.leave(left.roomCode(), left.player().id()));
            close(connection);
        }
        redis.delete(aliveKey(connections.replicaId()));
        redis.opsForSet().remove(REPLICAS, connections.replicaId());
    }

    /** The browser then connects again by itself. */
    private void close(RoomConnections.Connection connection) {
        try {
            connection.out().close(CloseStatus.SERVICE_RESTARTED);
        } catch (IOException e) {
            log.debug("Socket of {} was already closed", connection.player().id());
        }
    }

    private static String aliveKey(String replica) {
        return "spotsquad:replica:" + replica + ":alive";
    }
}
