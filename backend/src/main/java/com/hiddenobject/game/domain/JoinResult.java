package com.hiddenobject.game.domain;

public sealed interface JoinResult {
    record Joined(boolean firstConnection, RoomView view) implements JoinResult {}
    record Full() implements JoinResult {}
    record Closed() implements JoinResult {}
}
