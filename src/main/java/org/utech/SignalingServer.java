package org.utech;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class SignalingServer extends WebSocketServer {

    private static final Logger log = LoggerFactory.getLogger(SignalingServer.class);

    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    private final Map<WebSocket, Room> connToRoom = new ConcurrentHashMap<>();

    public SignalingServer(int port) {
        super(new InetSocketAddress(port));
    }

    @Override
    public void onOpen(WebSocket conn, ClientHandshake handshake) {
        log.info("Connection from {}", conn.getRemoteSocketAddress());
    }

    @Override
    public void onClose(WebSocket conn, int code, String reason, boolean remote) {
        Room room = connToRoom.remove(conn);
        if (room != null) {
            room.remove(conn);
            log.info("Peer left room '{}'", room.getId());
        }
    }

    @Override
    public void onMessage(WebSocket conn, String raw) {
        try {
            SignalingMessage msg = json.readValue(raw, SignalingMessage.class);
            if ("JOIN".equals(msg.type)) {
                handleJoin(conn, msg);
            } else {
                // Relay everything else (ICE_INFO, QUIC_READY, …) to the other peer.
                Room room = connToRoom.get(conn);
                if (room != null) {
                    room.relay(conn, raw);
                } else {
                    sendError(conn, "not in a room");
                }
            }
        } catch (Exception e) {
            log.error("Error processing message: {}", e.getMessage());
            sendError(conn, e.getMessage());
        }
    }

    private void handleJoin(WebSocket conn, SignalingMessage msg) throws Exception {
        if (msg.room == null || msg.role == null) {
            sendError(conn, "JOIN requires room and role");
            return;
        }
        Room room = rooms.computeIfAbsent(msg.room, Room::new);
        if (!room.join(conn, msg.role)) {
            sendError(conn, "room '" + msg.room + "' is full or invalid role");
            return;
        }
        connToRoom.put(conn, room);
        log.info("Peer joined room '{}' as '{}'", msg.room, msg.role);

        if (room.isFull()) {
            room.broadcastAll(json.writeValueAsString(SignalingMessage.peerReady()));
            log.info("Room '{}' full — sent PEER_READY to both peers", msg.room);
        }
    }

    private void sendError(WebSocket conn, String reason) {
        try {
            conn.send(json.writeValueAsString(SignalingMessage.error(reason)));
        } catch (Exception ignored) {}
    }

    @Override
    public void onError(WebSocket conn, Exception ex) {
        log.error("WebSocket error on {}: {}", conn != null ? conn.getRemoteSocketAddress() : "?", ex.getMessage());
    }

    @Override
    public void onStart() {
        log.info("Signaling server started on port {}", getPort());
    }
}
