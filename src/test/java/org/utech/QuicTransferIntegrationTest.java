package org.utech;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.utech.transport.QuicReceiver;
import org.utech.transport.QuicSender;

import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * End-to-end QUIC transfer test over loopback, without ICE.
 * Uses plain DatagramSocket instances as stand-ins for ICE sockets.
 */
@Timeout(30)
class QuicTransferIntegrationTest {

    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    @TempDir Path tmpDir;

    private DatagramSocket receiverSocket;
    private DatagramSocket senderSocket;

    @AfterEach
    void tearDown() {
        if (receiverSocket != null && !receiverSocket.isClosed()) receiverSocket.close();
        if (senderSocket   != null && !senderSocket.isClosed())   senderSocket.close();
    }

    @Test
    void transfer_small_text_file() throws Exception {
        assertTransfer("Hello, ICE+QUIC P2P world!\n".getBytes());
    }

    @Test
    void transfer_binary_data_1kb() throws Exception {
        assertTransfer(randomBytes(1024));
    }

    @Test
    void transfer_binary_data_64kb() throws Exception {
        assertTransfer(randomBytes(64 * 1024));
    }

    @Test
    void received_file_matches_sha256_of_sent_file() throws Exception {
        byte[] content = randomBytes(32 * 1024);
        Path inFile  = tmpDir.resolve("send.bin");
        Path outFile = tmpDir.resolve("recv.bin");
        Files.write(inFile, content);

        runTransfer(inFile, outFile);

        assertThat(sha256(Files.readAllBytes(outFile))).isEqualTo(sha256(content));
    }

    private void assertTransfer(byte[] content) throws Exception {
        Path inFile  = tmpDir.resolve("send.bin");
        Path outFile = tmpDir.resolve("recv.bin");
        Files.write(inFile, content);

        long[] counts = runTransfer(inFile, outFile);

        assertThat(counts[0]).isEqualTo(content.length); // sent
        assertThat(counts[1]).isEqualTo(content.length); // received
        assertThat(Files.readAllBytes(outFile)).isEqualTo(content);
    }

    private long[] runTransfer(Path inFile, Path outFile) throws Exception {
        receiverSocket = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0));
        senderSocket   = new DatagramSocket(new InetSocketAddress(LOOPBACK, 0));
        InetSocketAddress receiverAddr = new InetSocketAddress(LOOPBACK, receiverSocket.getLocalPort());

        try (QuicReceiver receiver = new QuicReceiver(outFile)) {
            receiver.startServer(receiverSocket);

            CompletableFuture<Long> sendFuture = CompletableFuture.supplyAsync(() -> {
                try { return QuicSender.send(senderSocket, receiverAddr, inFile); }
                catch (Exception e) { throw new RuntimeException(e); }
            });

            long bytesReceived = receiver.awaitDone(20_000);
            long bytesSent     = sendFuture.get(10, TimeUnit.SECONDS);
            return new long[]{bytesSent, bytesReceived};
        }
    }

    private static byte[] randomBytes(int length) {
        byte[] b = new byte[length];
        new Random(42L).nextBytes(b);
        return b;
    }

    private static String sha256(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
}
