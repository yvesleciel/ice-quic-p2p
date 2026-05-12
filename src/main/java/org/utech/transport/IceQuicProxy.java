package org.utech.transport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Bidirectional UDP loopback bridge between the Kwik QUIC client and ice4j's
 * MultiplexingDatagramSocket.
 *
 * Problem: QuicClientConnection cannot accept an external DatagramSocket.
 * Solution: Kwik connects to a loopback socket (proxy port); this proxy
 * transparently relays packets to/from the actual ICE socket.
 *
 * From the network's perspective QUIC traffic flows through the ICE ports,
 * so NAT hole-punching established by ICE is fully exploited.
 *
 *   Kwik client ──► loopback:proxyPort ──► IceQuicProxy ──► iceSocket ──► remote:remoteAddr
 *               ◄──                    ◄──               ◄──iceSocket◄──
 */
public class IceQuicProxy implements Closeable {

    private static final Logger log = LoggerFactory.getLogger(IceQuicProxy.class);
    private static final int BUFFER_SIZE = 65536;

    private final DatagramSocket iceSocket;
    private final InetSocketAddress remoteIceAddr;
    private final DatagramSocket loopbackSocket;
    private final AtomicReference<InetSocketAddress> kwikAddr = new AtomicReference<>();
    private final ExecutorService executor;

    public IceQuicProxy(DatagramSocket iceSocket, InetSocketAddress remoteIceAddr) throws IOException {
        this.iceSocket      = iceSocket;
        this.remoteIceAddr  = remoteIceAddr;
        this.loopbackSocket = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));

        AtomicInteger threadIndex = new AtomicInteger();
        this.executor = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "ice-quic-proxy-" + threadIndex.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /** @return the loopback port Kwik client should connect to */
    public int getProxyPort() {
        return loopbackSocket.getLocalPort();
    }

    public void start() {
        executor.submit(this::forwardToRemote);
        executor.submit(this::forwardToKwik);
        log.info("IceQuicProxy started — loopback:{} → iceSocket → {}",
                loopbackSocket.getLocalPort(), remoteIceAddr);
    }

    /** Kwik → loopbackSocket → iceSocket → remote */
    private void forwardToRemote() {
        byte[] buf = new byte[BUFFER_SIZE];
        while (!Thread.currentThread().isInterrupted()) {
            DatagramPacket pkt = new DatagramPacket(buf, buf.length);
            try {
                loopbackSocket.receive(pkt);
                kwikAddr.compareAndSet(null, new InetSocketAddress(pkt.getAddress(), pkt.getPort()));
                iceSocket.send(new DatagramPacket(pkt.getData(), pkt.getLength(), remoteIceAddr));
            } catch (IOException e) {
                if (!Thread.currentThread().isInterrupted()) log.debug("proxy fwd stopped: {}", e.getMessage());
                break;
            }
        }
    }

    /** iceSocket → loopbackSocket → Kwik */
    private void forwardToKwik() {
        byte[] buf = new byte[BUFFER_SIZE];
        while (!Thread.currentThread().isInterrupted()) {
            DatagramPacket pkt = new DatagramPacket(buf, buf.length);
            try {
                iceSocket.receive(pkt);
                InetSocketAddress kwik = kwikAddr.get();
                if (kwik != null) {
                    loopbackSocket.send(new DatagramPacket(pkt.getData(), pkt.getLength(), kwik));
                }
            } catch (IOException e) {
                if (!Thread.currentThread().isInterrupted()) log.debug("proxy rev stopped: {}", e.getMessage());
                break;
            }
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
        loopbackSocket.close();
    }
}
