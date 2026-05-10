package org.utech;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.concurrent.TimeoutException;

public class SignalingClient extends WebSocketClient {

    private static final Logger log = LoggerFactory.getLogger(SignalingClient.class);

    private final ObjectMapper json = new ObjectMapper();

    private final Object peerReadyLock = new Object();
    private volatile boolean peerReady = false;

    private final Object iceLock = new Object();
    private volatile SignalingMessage remoteIceInfo = null;

    private final Object quicLock = new Object();
    private volatile Integer remoteQuicPort = null;

    public SignalingClient(URI uri) {
        super(uri);
    }

    @Override
    public void onOpen(ServerHandshake handshake) {
        log.debug("Connected to signaling server");
    }

    @Override
    public void onMessage(String raw) {
        SignalingMessage msg;
        try {
            msg = json.readValue(raw, SignalingMessage.class);
        } catch (Exception e) {
            log.error("Failed to parse signaling message: {}", e.getMessage());
            return;
        }
        switch (msg.type) {
            case "PEER_READY" -> {
                synchronized (peerReadyLock) {
                    peerReady = true;
                    peerReadyLock.notifyAll();
                }
            }
            case "ICE_INFO" -> {
                synchronized (iceLock) {
                    remoteIceInfo = msg;
                    iceLock.notifyAll();
                }
            }
            case "QUIC_READY" -> {
                synchronized (quicLock) {
                    remoteQuicPort = msg.quicPort;
                    quicLock.notifyAll();
                }
            }
            case "ERROR" -> log.error("Signaling error from server: {}", msg.reason);
            default -> log.warn("Unknown message type: {}", msg.type);
        }
    }

    @Override
    public void onClose(int code, String reason, boolean remote) {
        log.debug("Signaling connection closed (code={}, reason={})", code, reason);
    }

    @Override
    public void onError(Exception ex) {
        log.error("Signaling client error: {}", ex.getMessage());
    }

    public void sendMessage(SignalingMessage msg) throws Exception {
        send(json.writeValueAsString(msg));
    }

    public void awaitPeerReady(long timeoutMs) throws InterruptedException, TimeoutException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (peerReadyLock) {
            while (!peerReady) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) throw new TimeoutException("Peer did not join within " + timeoutMs + " ms");
                peerReadyLock.wait(remaining);
            }
        }
    }

    public SignalingMessage awaitIceInfo(long timeoutMs) throws InterruptedException, TimeoutException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (iceLock) {
            while (remoteIceInfo == null) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) throw new TimeoutException("No ICE_INFO received within " + timeoutMs + " ms");
                iceLock.wait(remaining);
            }
            return remoteIceInfo;
        }
    }

    public int awaitQuicReady(long timeoutMs) throws InterruptedException, TimeoutException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (quicLock) {
            while (remoteQuicPort == null) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) throw new TimeoutException("No QUIC_READY received within " + timeoutMs + " ms");
                quicLock.wait(remaining);
            }
            return remoteQuicPort;
        }
    }
}
