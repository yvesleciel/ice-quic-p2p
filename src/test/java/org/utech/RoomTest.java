package org.utech;

import org.java_websocket.WebSocket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.utech.signaling.Room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class RoomTest {

    private WebSocket sender;
    private WebSocket receiver;
    private Room room;

    @BeforeEach
    void setUp() {
        sender   = mock(WebSocket.class);
        receiver = mock(WebSocket.class);
        when(sender.isOpen()).thenReturn(true);
        when(receiver.isOpen()).thenReturn(true);
        room = new Room("test-room");
    }

    @Test
    void isFull_false_when_empty() {
        assertThat(room.isFull()).isFalse();
    }

    @Test
    void isFull_false_after_one_peer() {
        room.join(sender, "send");
        assertThat(room.isFull()).isFalse();
    }

    @Test
    void isFull_true_after_both_peers() {
        room.join(sender, "send");
        room.join(receiver, "recv");
        assertThat(room.isFull()).isTrue();
    }

    @Test
    void join_returns_false_for_duplicate_role() {
        room.join(sender, "send");
        boolean second = room.join(mock(WebSocket.class), "send");
        assertThat(second).isFalse();
    }

    @Test
    void join_returns_false_for_unknown_role() {
        assertThat(room.join(sender, "observe")).isFalse();
    }

    @Test
    void relay_from_sender_delivers_to_receiver() {
        room.join(sender, "send");
        room.join(receiver, "recv");

        room.relay(sender, "hello");

        verify(receiver).send("hello");
        verify(sender, never()).send(anyString());
    }

    @Test
    void relay_from_receiver_delivers_to_sender() {
        room.join(sender, "send");
        room.join(receiver, "recv");

        room.relay(receiver, "pong");

        verify(sender).send("pong");
        verify(receiver, never()).send(anyString());
    }

    @Test
    void broadcastAll_sends_to_both_peers() {
        room.join(sender, "send");
        room.join(receiver, "recv");

        room.broadcastAll("PEER_READY");

        verify(sender).send("PEER_READY");
        verify(receiver).send("PEER_READY");
    }

    @Test
    void remove_sender_makes_room_not_full() {
        room.join(sender, "send");
        room.join(receiver, "recv");

        room.remove(sender);

        assertThat(room.isFull()).isFalse();
    }

    @Test
    void relay_does_nothing_if_peer_closed() {
        when(receiver.isOpen()).thenReturn(false);
        room.join(sender, "send");
        room.join(receiver, "recv");

        room.relay(sender, "msg");

        verify(receiver, never()).send(anyString());
    }
}
