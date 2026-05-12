package org.utech.signaling;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * WebSocket-based implementation of {@link SignalingChannel}.
 *
 * All await methods use CompletableFuture so that:
 * - Thread safety is handled by the JDK (no manual synchronized/volatile)
 * - An ERROR message immediately fails all pending futures
 * - Timeout is expressed directly via Future.get(timeout, unit)
 */
public class SignalingClient extends WebSocketClient implements SignalingChannel {

    private static final Logger log = LoggerFactory.getLogger(SignalingClient.class);

    private final ObjectMapper json = new ObjectMapper();

    private final CompletableFuture<Void>            peerReadyFuture = new CompletableFuture<>();
    private final CompletableFuture<SignalingMessage> iceInfoFuture   = new CompletableFuture<>();
    private final CompletableFuture<Void>            quicReadyFuture = new CompletableFuture<>();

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
            case "PEER_READY" -> peerReadyFuture.complete(null);
            case "ICE_INFO"   -> iceInfoFuture.complete(msg);
            case "QUIC_READY" -> quicReadyFuture.complete(null);
            case "ERROR"      -> {
                RuntimeException ex = new RuntimeException("Signaling error: " + msg.reason);
                peerReadyFuture.completeExceptionally(ex);
                iceInfoFuture.completeExceptionally(ex);
                quicReadyFuture.completeExceptionally(ex);
                log.error("Signaling error from server: {}", msg.reason);
            }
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

    @Override
    public void sendMessage(SignalingMessage msg) throws Exception {
        send(json.writeValueAsString(msg));
    }

    @Override
    public void awaitPeerReady(long timeoutMs) throws Exception {
        get(peerReadyFuture, timeoutMs);
    }

    @Override
    public SignalingMessage awaitIceInfo(long timeoutMs) throws Exception {
        return get(iceInfoFuture, timeoutMs);
    }

    @Override
    public void awaitQuicReady(long timeoutMs) throws Exception {
        get(quicReadyFuture, timeoutMs);
    }

    // close() is inherited from WebSocketClient — satisfies AutoCloseable without override

    private static <T> T get(CompletableFuture<T> future, long timeoutMs) throws Exception {
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new TimeoutException("Signaling await timed out after " + timeoutMs + " ms");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw cause instanceof Exception ? (Exception) cause : new RuntimeException(cause);
        }
    }
}
