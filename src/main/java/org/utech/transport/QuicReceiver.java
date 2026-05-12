package org.utech.transport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tech.kwik.core.QuicConnection;
import tech.kwik.core.QuicStream;
import tech.kwik.core.log.SysOutLogger;
import tech.kwik.core.server.ApplicationProtocolConnection;
import tech.kwik.core.server.ApplicationProtocolConnectionFactory;
import tech.kwik.core.server.ServerConnector;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * QUIC receiver: binds a Kwik server to the ICE-selected socket and writes
 * incoming stream data to a file.
 *
 * The socket passed to startServer() should be ice4j's MultiplexingDatagramSocket
 * (from component.getSocket()). Kwik reads non-STUN packets from it; ice4j
 * continues to handle STUN keepalives on the same port.
 */
public class QuicReceiver implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(QuicReceiver.class);
    private static final String ALPN        = "p2p";
    private static final char[] KS_PASSWORD = "changeit".toCharArray();
    private static final String KS_ALIAS    = "server";

    private final Path outPath;
    private ServerConnector serverConnector;
    private final CompletableFuture<Long> receiveDone = new CompletableFuture<>();

    public QuicReceiver(Path outPath) {
        this.outPath = outPath;
    }

    /**
     * Starts the Kwik server on the ICE-selected socket.
     * The port is the ICE local port — no separate port announcement is needed.
     */
    public void startServer(DatagramSocket iceSocket) throws Exception {
        KeyStore ks = CertUtil.generateSelfSigned(KS_ALIAS, KS_PASSWORD);

        serverConnector = ServerConnector.builder()
                .withSocket(iceSocket)
                .withKeyStore(ks, KS_ALIAS, KS_PASSWORD)
                .withLogger(new SysOutLogger())
                .build();

        serverConnector.registerApplicationProtocol(ALPN, new ApplicationProtocolConnectionFactory() {
            @Override
            public ApplicationProtocolConnection createConnection(String protocol, QuicConnection conn) {
                return new ApplicationProtocolConnection() {
                    @Override
                    public void acceptPeerInitiatedStream(QuicStream stream) {
                        receiveStream(stream);
                    }
                };
            }
        });

        serverConnector.start();
        log.info("QUIC server on ICE socket port {}", iceSocket.getLocalPort());
    }

    private void receiveStream(QuicStream stream) {
        log.info("Incoming QUIC stream — receiving file...");
        try (InputStream in  = stream.getInputStream();
             OutputStream out = Files.newOutputStream(outPath)) {
            byte[] buf = new byte[65536];
            long total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                total += n;
            }
            log.info("Received {} bytes → {}", total, outPath);
            receiveDone.complete(total);
        } catch (Exception e) {
            receiveDone.completeExceptionally(e);
            log.error("Error receiving file: {}", e.getMessage());
        }
    }

    /**
     * Blocks until the file is fully received.
     *
     * @return number of bytes received
     */
    public long awaitDone(long timeoutMs) throws Exception {
        try {
            return receiveDone.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            throw new TimeoutException("File receive timed out after " + timeoutMs + " ms");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw cause instanceof Exception ? (Exception) cause : new RuntimeException(cause);
        }
    }

    @Override
    public void close() throws Exception {
        if (serverConnector != null) serverConnector.close();
    }
}
