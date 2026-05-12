package org.utech.transport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tech.kwik.core.QuicClientConnection;
import tech.kwik.core.QuicStream;
import tech.kwik.core.log.SysOutLogger;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * QUIC sender: connects to a remote QUIC server via the ICE socket and streams a file.
 *
 * Because Kwik's client API does not support socket injection, an IceQuicProxy
 * bridges Kwik's loopback connection to the ICE socket. From the network's perspective
 * QUIC packets travel through the ICE-selected ports.
 */
public class QuicSender {

    private static final Logger log = LoggerFactory.getLogger(QuicSender.class);
    private static final String ALPN = "p2p";

    /**
     * How long to wait after stream FIN before sending CONNECTION_CLOSE.
     *
     * Kwik dispatches acceptPeerInitiatedStream asynchronously. If CONNECTION_CLOSE
     * is sent before the dispatch, the receiver's read() throws StreamClosedException.
     * In production (real network) QUIC buffering prevents this race; in in-process
     * loopback tests the window is too tight without explicit delay.
     *
     * V1 PoC limitation — replace with a proper drain mechanism in V2.
     */
    private static final int CLOSE_DRAIN_MS = 500;

    private QuicSender() {}

    /**
     * Sends {@code file} to the remote peer using QUIC over the ICE socket.
     *
     * @param iceSocket     sender's MultiplexingDatagramSocket (from IceAgentRunner)
     * @param remoteIceAddr receiver's ICE transport address (selected pair remote)
     * @param file          file to send
     * @return number of bytes sent
     */
    public static long send(DatagramSocket iceSocket, InetSocketAddress remoteIceAddr, Path file)
            throws Exception {
        try (IceQuicProxy proxy = new IceQuicProxy(iceSocket, remoteIceAddr)) {
            proxy.start();

            URI uri = URI.create("https://localhost:" + proxy.getProxyPort());
            log.info("Connecting QUIC via ICE proxy (loopback:{}) → {}", proxy.getProxyPort(), remoteIceAddr);

            QuicClientConnection connection = QuicClientConnection.newBuilder()
                    .uri(uri)
                    .applicationProtocol(ALPN)
                    .noServerCertificateCheck()
                    .logger(new SysOutLogger())
                    .build();

            connection.connect();
            log.info("QUIC handshake complete");

            long total = 0;
            QuicStream stream = connection.createStream(false);

            try (OutputStream out = stream.getOutputStream();
                 InputStream in   = Files.newInputStream(file)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    total += n;
                }
            }

            Thread.sleep(CLOSE_DRAIN_MS);
            connection.close();
            log.info("QUIC connection closed — {} bytes sent", total);
            return total;
        }
    }
}
