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
 * V1b: QUIC runs on the ICE-selected UDP socket.
 *
 * Receiver: ServerConnector.withSocket(iceSocket) — Kwik server bound to the ICE port.
 * Sender:   IceQuicProxy bridges the Kwik client (loopback) to the ICE socket,
 *           so QUIC packets on the wire use the ICE-selected ports.
 */
public class QuicTransport {

    private static final Logger log = LoggerFactory.getLogger(QuicTransport.class);
    private static final String ALPN        = "p2p";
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
     * Starts the Kwik QUIC server on the ICE-selected socket.
     * The port is the ICE local port — no separate port announcement needed.
     *
     * @param iceSocket the MultiplexingDatagramSocket from component.getSocket()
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
                        handleIncomingStream(stream);
                    }
                };
            }
        });

        serverConnector.start();
        log.info("QUIC server on ICE socket port {}", iceSocket.getLocalPort());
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
     * Uses IceQuicProxy so that QUIC packets travel through the ICE socket.
     *
     * @param iceSocket     the sender's MultiplexingDatagramSocket from component.getSocket()
     * @param remoteIceAddr the receiver's ICE transport address (selected pair remote)
     * @param file          file to send
     */
    public void send(DatagramSocket iceSocket, InetSocketAddress remoteIceAddr, Path file) throws Exception {
        try (IceQuicProxy proxy = new IceQuicProxy(iceSocket, remoteIceAddr)) {
            proxy.start();

            // Kwik connects to the loopback proxy; the proxy relays via the ICE socket
            URI uri = URI.create("https://localhost:" + proxy.getProxyPort());
            log.info("Connecting QUIC via ICE proxy (loopback:{}) → {}",
                    proxy.getProxyPort(), remoteIceAddr);

            QuicClientConnection connection = QuicClientConnection.newBuilder()
                    .uri(uri)
                    .applicationProtocol(ALPN)
                    .noServerCertificateCheck()
                    .logger(new SysOutLogger())
                    .build();

            connection.connect();
            log.info("QUIC handshake complete");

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
    }
}
