package org.utech.signaling;

import org.java_websocket.WebSocket;

import java.util.concurrent.atomic.AtomicReference;

public class Room {

    private final String id;
    private final AtomicReference<WebSocket> sender   = new AtomicReference<>();
    private final AtomicReference<WebSocket> receiver = new AtomicReference<>();

    public Room(String id) {
        this.id = id;
    }

    public String getId() {
        return id;
    }

    public boolean join(WebSocket conn, String role) {
        if ("send".equals(role)) {
            return sender.compareAndSet(null, conn);
        } else if ("recv".equals(role)) {
            return receiver.compareAndSet(null, conn);
        }
        return false;
    }

    public boolean isFull() {
        return sender.get() != null && receiver.get() != null;
    }

    public void relay(WebSocket from, String message) {
        WebSocket to = (from == sender.get()) ? receiver.get() : sender.get();
        if (to != null && to.isOpen()) {
            to.send(message);
        }
    }

    public void broadcastAll(String message) {
        WebSocket s = sender.get();
        WebSocket r = receiver.get();
        if (s != null && s.isOpen()) s.send(message);
        if (r != null && r.isOpen()) r.send(message);
    }

    public void remove(WebSocket conn) {
        sender.compareAndSet(conn, null);
        receiver.compareAndSet(conn, null);
    }
}
