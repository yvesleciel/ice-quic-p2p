package org.utech;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tech.kwik.core.QuicClientConnection;
import tech.kwik.core.QuicConnection;
import tech.kwik.core.QuicStream;
import tech.kwik.core.log.SysOutLogger;
import tech.kwik.core.server.ApplicationProtocolConnection;
import tech.kwik.core.server.ApplicationProtocolConnectionFactory;
import tech.kwik.core.server.ServerConnector;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Thin wrapper around Kwik (QUIC library).
 *
 * V1 limitation: QUIC uses its own UDP socket, separate from the ICE socket.
 * This means true socket multiplexing (STUN + QUIC on the same port) is NOT
 * implemented yet. The ICE phase establishes the reachable remote IP; QUIC
 * then connects to that IP on a separately negotiated port (via QUIC_READY).
 * This works on LAN / same-host tests. NAT traversal over the ICE socket
 * is planned for a later milestone.
 */
public class QuicTransport {

    private static final Logger log = LoggerFactory.getLogger(QuicTransport.class);
    private static final String ALPN = "p2p";
    private static final char[] KS_PASSWORD = "changeit".toCharArray();
    private static final String KS_ALIAS    = "server";

    private final Path outPath;
    private ServerConnector serverConnector;

    private final CountDownLatch receiveDone = new CountDownLatch(1);
    private volatile Exception   receiveError;

    /** Use this constructor for the receiver role. */
    public QuicTransport(Path outPath) {
        this.outPath = outPath;
    }

    /**
     * Starts a Kwik QUIC server on a free UDP port.
     *
     * @return the local port the server is listening on
     */
    public int startServer() throws Exception {
        KeyStore ks = CertUtil.generateSelfSigned(KS_ALIAS, KS_PASSWORD);

        int port = findFreeUdpPort();

        serverConnector = ServerConnector.builder()
                .withPort(port)
                .withKeyStore(ks, KS_ALIAS, KS_PASSWORD)
                .withLogger(new SysOutLogger())
                .build();

        serverConnector.registerApplicationProtocol(ALPN, new ApplicationProtocolConnectionFactory() {
            @Override
            public ApplicationProtocolConnection createConnection(String protocol, QuicConnection conn) {
                return new ApplicationProtocolConnection() {
                    @Override
                    public void acceptPeerInitiatedStream(QuicStream stream) {
                        handleIncomingStream(stream);
                    }
                };
            }
        });

        serverConnector.start();
        log.info("QUIC server listening on UDP port {}", port);
        return port;
    }

    private void handleIncomingStream(QuicStream stream) {
        log.info("Incoming QUIC stream — receiving file...");
        try (InputStream in = stream.getInputStream();
             OutputStream out = Files.newOutputStream(outPath)) {
            byte[] buf = new byte[65536];
            long total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                total += n;
            }
            log.info("Received {} bytes → {}", total, outPath);
        } catch (Exception e) {
            receiveError = e;
            log.error("Error receiving file: {}", e.getMessage());
        } finally {
            receiveDone.countDown();
        }
    }

    /**
     * Blocks until the file has been fully received, or throws on timeout/error.
     */
    public void awaitDone(long timeoutMs) throws Exception {
        if (!receiveDone.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            throw new TimeoutException("File receive timed out after " + timeoutMs + " ms");
        }
        if (receiveError != null) {
            throw receiveError;
        }
        if (serverConnector != null) {
            serverConnector.close();
        }
    }

    /**
     * Connects to the receiver as a QUIC client and streams the file.
     */
    public void send(String remoteIp, int remoteQuicPort, Path file) throws Exception {
        String host = remoteIp.contains(":") ? "[" + remoteIp + "]" : remoteIp;
        URI uri = URI.create("https://" + host + ":" + remoteQuicPort);
        log.info("Connecting QUIC to {}", uri);

        QuicClientConnection connection = QuicClientConnection.newBuilder()
                .uri(uri)
                .applicationProtocol(ALPN)
                .noServerCertificateCheck()
                .logger(new SysOutLogger())
                .build();

        connection.connect();
        log.info("QUIC handshake complete");

        // Bidirectional stream: sender writes, receiver reads via acceptPeerInitiatedStream
        QuicStream stream = connection.createStream(false);

        try (OutputStream out = stream.getOutputStream();
             InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[65536];
            long total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                total += n;
            }
            log.info("Sent {} bytes", total);
        }

        connection.close();
        log.info("QUIC connection closed");
    }

    private static int findFreeUdpPort() throws Exception {
        try (DatagramSocket s = new DatagramSocket(new InetSocketAddress(0))) {
            return s.getLocalPort();
        }
    }
}
