package org.utech.signaling;

/**
 * Contract for the signaling layer used by both peers to exchange ICE information
 * and synchronize the start of the QUIC connection.
 *
 * The only current implementation is {@link SignalingClient} (WebSocket-based).
 * Separating the interface from the implementation allows App to depend on the
 * abstraction and makes the signaling transport swappable in V2.
 */
public interface SignalingChannel extends AutoCloseable {

    void sendMessage(SignalingMessage msg) throws Exception;

    /** Blocks until the remote peer has joined the same room. */
    void awaitPeerReady(long timeoutMs) throws Exception;

    /** Blocks until the remote peer's ICE_INFO message is received. */
    SignalingMessage awaitIceInfo(long timeoutMs) throws Exception;

    /** Blocks until the remote peer signals its QUIC server is ready. */
    void awaitQuicReady(long timeoutMs) throws Exception;
}
