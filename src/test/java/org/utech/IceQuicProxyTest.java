package org.utech;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.utech.transport.IceQuicProxy;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

@Timeout(10)
class IceQuicProxyTest {

    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    private DatagramSocket remoteSocket;
    private DatagramSocket iceSocket;
    private DatagramSocket kwikSocket;
    private IceQuicProxy proxy;

    @AfterEach
    void tearDown() throws Exception {
        if (proxy      != null) proxy.close();
        if (kwikSocket != null) kwikSocket.close();
        if (iceSocket  != null) iceSocket.close();
        if (remoteSocket != null) remoteSocket.close();
    }

    @Test
    void proxy_forwards_packet_from_kwik_to_remote() throws Exception {
        remoteSocket = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0));
        iceSocket    = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0));
        InetSocketAddress remoteAddr = new InetSocketAddress(LOOPBACK, remoteSocket.getLocalPort());

        proxy = new IceQuicProxy(iceSocket, remoteAddr);
        proxy.start();

        kwikSocket = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0));
        byte[] payload = "hello-remote".getBytes(StandardCharsets.UTF_8);
        kwikSocket.send(new DatagramPacket(payload, payload.length,
                new InetSocketAddress(LOOPBACK, proxy.getProxyPort())));

        remoteSocket.setSoTimeout(3000);
        DatagramPacket received = new DatagramPacket(new byte[64], 64);
        remoteSocket.receive(received);

        assertThat(new String(received.getData(), 0, received.getLength(), StandardCharsets.UTF_8))
                .isEqualTo("hello-remote");
    }

    @Test
    void proxy_forwards_response_from_remote_to_kwik() throws Exception {
        remoteSocket = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0));
        iceSocket    = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0));
        InetSocketAddress remoteAddr = new InetSocketAddress(LOOPBACK, remoteSocket.getLocalPort());
        InetSocketAddress iceAddr    = new InetSocketAddress(LOOPBACK, iceSocket.getLocalPort());

        proxy = new IceQuicProxy(iceSocket, remoteAddr);
        proxy.start();

        kwikSocket = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0));
        byte[] forward = "trigger".getBytes(StandardCharsets.UTF_8);
        kwikSocket.send(new DatagramPacket(forward, forward.length,
                new InetSocketAddress(LOOPBACK, proxy.getProxyPort())));

        remoteSocket.setSoTimeout(3000);
        remoteSocket.receive(new DatagramPacket(new byte[64], 64));

        byte[] response = "hello-kwik".getBytes(StandardCharsets.UTF_8);
        remoteSocket.send(new DatagramPacket(response, response.length, iceAddr));

        kwikSocket.setSoTimeout(3000);
        DatagramPacket kwikReceived = new DatagramPacket(new byte[64], 64);
        kwikSocket.receive(kwikReceived);

        assertThat(new String(kwikReceived.getData(), 0, kwikReceived.getLength(), StandardCharsets.UTF_8))
                .isEqualTo("hello-kwik");
    }

    @Test
    void proxy_stops_forwarding_after_close() throws Exception {
        remoteSocket = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0));
        iceSocket    = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0));
        InetSocketAddress remoteAddr = new InetSocketAddress(LOOPBACK, remoteSocket.getLocalPort());

        proxy = new IceQuicProxy(iceSocket, remoteAddr);
        proxy.start();
        int proxyPort = proxy.getProxyPort();
        proxy.close();

        kwikSocket = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0));
        byte[] payload = "should-not-arrive".getBytes(StandardCharsets.UTF_8);
        kwikSocket.send(new DatagramPacket(payload, payload.length,
                new InetSocketAddress(LOOPBACK, proxyPort)));

        remoteSocket.setSoTimeout(500);
        try {
            remoteSocket.receive(new DatagramPacket(new byte[64], 64));
            org.junit.jupiter.api.Assertions.fail("Packet arrived at remote after proxy.close()");
        } catch (java.net.SocketTimeoutException expected) {}
    }
}
