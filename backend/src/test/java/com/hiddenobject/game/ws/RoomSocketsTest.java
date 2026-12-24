package com.hiddenobject.game.ws;

import com.hiddenobject.TestcontainersConfiguration;
import com.hiddenobject.game.GameProperties;
import com.hiddenobject.game.application.GameService;
import com.hiddenobject.game.application.RoomStore;
import com.hiddenobject.game.domain.*;
import com.hiddenobject.game.ws.protocol.ServerMessage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class RoomSocketsTest {
    private static final Level LEVEL = new Level(1, "/levels/test.png", 800, 600, new Difficulty(2), List.of(
            new HiddenObject("key", "Key", new Rect(0.4, 0.4, 0.2, 0.2)),
            new HiddenObject("cup", "Cup", new Rect(0.0, 0.0, 0.1, 0.1))));
    private static final MutableClock CLOCK = new MutableClock();

    @TestBean
    Clock clock;

    static Clock clock() {
        return CLOCK;
    }

    @MockitoSpyBean
    GameService game;
    @MockitoSpyBean
    RoomStore rooms;
    @Autowired
    GameSocketHandler handler;
    @Autowired
    RoomConnections connections;
    @Autowired
    ReplicaPresence presence;
    @Autowired
    RoundTimer timer;
    @Autowired
    StringRedisTemplate redis;
    @Autowired
    RedisConnectionFactory redisConnections;
    @Autowired
    GameProperties properties;

    record Browser(WebSocketSession socket, List<String> received) {
        boolean got(String... parts) {
            return received.stream().anyMatch(frame -> List.of(parts).stream().allMatch(frame::contains));
        }
    }

    private static Browser browser(String code, String playerId) throws Exception {
        Browser browser = new Browser(mock(WebSocketSession.class), new CopyOnWriteArrayList<>());
        when(browser.socket.getId()).thenReturn(UUID.randomUUID().toString());
        when(browser.socket.isOpen()).thenReturn(true);
        when(browser.socket.getAttributes()).thenReturn(new HashMap<>(Map.of(
                "playerId", playerId, "nickname", playerId, GameHandshakeInterceptor.ROOM_CODE, code)));
        doAnswer(call -> browser.received.add(call.<TextMessage>getArgument(0).getPayload()))
                .when(browser.socket).sendMessage(any());
        return browser;
    }

    private Browser connect(String code, String playerId) throws Exception {
        Browser browser = browser(code, playerId);
        handler.afterConnectionEstablished(browser.socket);
        return browser;
    }

    private RoomView view(String code) {
        return rooms.read(code, Room::view).orElseThrow();
    }

    private List<String> online(String code) {
        return view(code).players().stream().filter(RoomView.PlayerView::online).map(p -> p.player().id()).toList();
    }

    @Test
    void everyoneIsToldWhenAReturningHostIsHostAgain() throws Exception {
        String code = game.createRoom();
        Browser ann = connect(code, "ann");
        Browser bob = connect(code, "bob");
        handler.afterConnectionClosed(ann.socket, CloseStatus.GOING_AWAY);
        await().until(() -> bob.got("player_left", "\"hostId\":\"bob\""));

        connect(code, "ann");

        assertThat(view(code).hostId()).isEqualTo("ann");
        await().until(() -> bob.got("player_joined", "\"hostId\":\"ann\""));
    }

    @Test
    void oneFailingRoomDoesNotHideTheRoundOverOfAnother() throws Exception {
        String code = game.createRoom();
        Browser ann = connect(code, "ann");
        rooms.update(code, room -> room.start("ann", LEVEL, GameMode.TIME_ATTACK));
        doReturn(List.of("BROKEN", code)).when(rooms).findCodesPastDeadline(any());
        doThrow(new IllegalStateException("kept changing")).when(rooms).update(eq("BROKEN"), any());
        CLOCK.advance(Duration.ofMinutes(2));

        timer.endExpiredRounds();

        await().until(() -> ann.got("round_over"));
    }

    @Test
    void aFailedJoinKeepsThePlayersOtherTabOnline() throws Exception {
        String code = game.createRoom();
        connect(code, "ann");
        Browser secondTab = browser(code, "ann");
        doThrow(new IllegalStateException("Redis is down")).when(game).join(eq(code), any());

        assertThatThrownBy(() -> handler.afterConnectionEstablished(secondTab.socket)).hasMessage("Redis is down");
        handler.afterConnectionClosed(secondTab.socket, CloseStatus.SERVER_ERROR); // what Spring does next

        assertThat(online(code)).containsExactly("ann");
    }

    @Test
    void broadcastsArriveInTheOrderTheyWereSent() throws Exception {
        List<String> delivered = new CopyOnWriteArrayList<>();
        CountDownLatch secondIsDone = new CountDownLatch(1);
        RoomConnections slowOnTheFirst = mock(RoomConnections.class);
        doAnswer(call -> {
            String event = call.getArgument(0);
            if (event.equals("first")) secondIsDone.await(500, TimeUnit.MILLISECONDS);
            if (event.equals("first") || event.equals("second")) delivered.add(event);
            if (event.equals("second")) secondIsDone.countDown();
            return null;
        }).when(slowOnTheFirst).deliver(anyString());
        var container = new WebSocketConfig(handler, properties).roomEvents(redisConnections, slowOnTheFirst);
        container.afterPropertiesSet();
        container.start();
        try {
            redis.convertAndSend(RoomConnections.CHANNEL, "first");
            redis.convertAndSend(RoomConnections.CHANNEL, "second");
            await().until(() -> delivered.size() == 2);
        } finally {
            container.destroy();
        }

        assertThat(delivered).containsExactly("first", "second");
    }

    // Known problems, not fixed yet: these tests pass because the problem is there.

    @Test
    void aFindBetweenJoiningAndTheSnapshotIsLost() throws Exception {
        String code = game.createRoom();
        Browser ann = connect(code, "ann");
        rooms.update(code, room -> room.start("ann", LEVEL, GameMode.COZY));
        Browser bob = browser(code, "bob");
        doAnswer(call -> {
            Object joined = call.callRealMethod();
            handler.handleMessage(ann.socket, new TextMessage("{\"type\":\"click\",\"x\":0.5,\"y\":0.5}"));
            await().until(() -> bob.got("\"type\":\"found\"")); // before his snapshot: the browser ignores it
            return joined;
        }).when(game).join(eq(code), eq(new Player("bob", "bob")));

        handler.afterConnectionEstablished(bob.socket);

        assertThat(view(code).foundBy()).containsKey("key");
        assertThat(bob.received).element(1).asString().contains("\"type\":\"snapshot\"", "\"found\":[]");
    }

    @Test
    void aReplicaWronglyTakenForDeadKeepsItsSocketsButItsPlayersStayOffline() throws Exception {
        String code = game.createRoom();
        Browser ann = connect(code, "ann");
        presence.heartbeat();
        redis.delete("spotsquad:replica:" + connections.replicaId() + ":alive"); // 15 s without a heartbeat reaching Redis

        otherReplica(handler).leaveForDeadReplicas();
        presence.heartbeat(); // it was alive all along

        assertThat(online(code)).isEmpty();
        connections.broadcast(code, new ServerMessage.Ping());
        await().until(() -> ann.got("ping")); // and yet she's connected
        assertThat(redis.getExpire("spotsquad:room:" + code, TimeUnit.SECONDS)).isLessThanOrEqualTo(120);
    }

    @Test
    void anInterruptedCleanupLeavesTwiceForTheSameSocket() throws Exception {
        String code = game.createRoom();
        for (String player : List.of("ann", "bob")) {
            rooms.update(code, room -> room.join(new Player(player, player))); // the socket on the dead replica
            connect(code, player);                                          // the new one, here
        }
        redis.opsForSet().add("spotsquad:replicas", "dead");
        redis.opsForHash().putAll(RoomConnections.socketsKey("dead"), Map.of("s1", code + "|ann", "s2", code + "|bob"));
        AtomicInteger calls = new AtomicInteger();
        GameSocketHandler failsOnTheSecond = mock(GameSocketHandler.class);
        doAnswer(call -> {
            if (calls.incrementAndGet() == 2) throw new IllegalStateException("Redis is down");
            handler.leave(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(failsOnTheSecond).leave(anyString(), anyString());

        assertThatThrownBy(() -> otherReplica(failsOnTheSecond).leaveForDeadReplicas()).hasMessage("Redis is down");
        assertThat(online(code)).hasSize(2); // right so far: both have their new socket
        redis.delete("spotsquad:cleanup:dead"); // a minute later the claim is gone, and someone tries again
        otherReplica(handler).leaveForDeadReplicas();

        assertThat(online(code)).hasSize(1); // both sockets here are still open
    }

    @Test
    void aSocketThatFallsTooFarBehindIsSilencedButNotClosed() throws Exception {
        Browser slow = browser("SLOW", "ann");
        CountDownLatch stuck = new CountDownLatch(1);
        CountDownLatch unblock = new CountDownLatch(1);
        doAnswer(call -> {
            stuck.countDown();
            unblock.await();
            return slow.received.add(call.<TextMessage>getArgument(0).getPayload());
        }).when(slow.socket).sendMessage(any());
        var connection = connections.register(slow.socket, "SLOW", new Player("ann", "Ann"));
        try {
            Thread sending = Thread.ofVirtual().start(() -> connections.deliver("SLOW\nfirst"));
            stuck.await();
            connections.deliver("SLOW\n" + "x".repeat(70_000)); // over the 64 KB buffer
            unblock.countDown();
            sending.join();
            slow.received.clear();

            connections.send(connection, new ServerMessage.Ping());

            assertThat(slow.received).isEmpty(); // from now on she gets nothing, not even a ping
            verify(slow.socket, never()).close(any());
            verify(slow.socket, never()).close();
        } finally {
            connections.unregister(slow.socket.getId());
        }
    }

    @Test
    void aFrameThatSaysNullIsNotAnsweredWithBadMessage() throws Exception {
        String code = game.createRoom();
        Browser ann = connect(code, "ann");

        assertThatThrownBy(() -> handler.handleMessage(ann.socket, new TextMessage("null")))
                .isInstanceOf(NullPointerException.class); // Spring then closes the socket
        assertThat(ann.got("bad_message")).isFalse();
    }

    private ReplicaPresence otherReplica(GameSocketHandler itsHandler) {
        RoomConnections itsConnections = mock(RoomConnections.class);
        when(itsConnections.replicaId()).thenReturn("replica-b");
        return new ReplicaPresence(redis, itsConnections, itsHandler);
    }
}
