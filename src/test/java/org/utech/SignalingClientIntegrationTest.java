package org.utech;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.utech.signaling.CandidateInfo;
import org.utech.signaling.SignalingClient;
import org.utech.signaling.SignalingMessage;
import org.utech.signaling.SignalingServer;

import java.net.ServerSocket;
import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(15)
class SignalingClientIntegrationTest {

    private SignalingServer server;
    private int port;
    private SignalingClient sender;
    private SignalingClient receiver;

    @BeforeEach
    void startServer() throws Exception {
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        server = new SignalingServer(port);
        server.start();
        Thread.sleep(200);
    }

    @AfterEach
    void stopAll() throws Exception {
        if (sender   != null && sender.isOpen())   sender.closeBlocking();
        if (receiver != null && receiver.isOpen()) receiver.closeBlocking();
        if (server   != null) server.stop(500);
    }

    @Test
    void peer_ready_fires_when_both_peers_join_same_room() throws Exception {
        sender   = connect();
        receiver = connect();
        sender.sendMessage(SignalingMessage.join("room-a", "send"));
        receiver.sendMessage(SignalingMessage.join("room-a", "recv"));

        sender.awaitPeerReady(5_000);
        receiver.awaitPeerReady(5_000);
    }

    @Test
    void ice_info_is_relayed_to_the_other_peer() throws Exception {
        sender   = connect();
        receiver = connect();
        sender.sendMessage(SignalingMessage.join("room-b", "send"));
        receiver.sendMessage(SignalingMessage.join("room-b", "recv"));
        sender.awaitPeerReady(5_000);
        receiver.awaitPeerReady(5_000);

        CandidateInfo c = new CandidateInfo();
        c.foundation = "1"; c.component = 1; c.transport = "udp";
        c.priority = 2113932031L; c.ip = "192.168.1.10"; c.port = 5000; c.type = "host";

        sender.sendMessage(SignalingMessage.iceInfo("ufrag-A", "pwd-A-1234567890", List.of(c)));

        SignalingMessage received = receiver.awaitIceInfo(5_000);
        assertThat(received.ufrag).isEqualTo("ufrag-A");
        assertThat(received.candidates).hasSize(1);
        assertThat(received.candidates.get(0).ip).isEqualTo("192.168.1.10");
    }

    @Test
    void quic_ready_is_relayed_to_the_other_peer() throws Exception {
        sender   = connect();
        receiver = connect();
        sender.sendMessage(SignalingMessage.join("room-c", "send"));
        receiver.sendMessage(SignalingMessage.join("room-c", "recv"));
        sender.awaitPeerReady(5_000);
        receiver.awaitPeerReady(5_000);

        receiver.sendMessage(SignalingMessage.quicReady());
        sender.awaitQuicReady(5_000);
    }

    @Test
    void duplicate_role_triggers_error_and_fails_pending_awaits() throws Exception {
        sender = connect();
        sender.sendMessage(SignalingMessage.join("room-d", "send"));

        SignalingClient duplicate = connect();
        try {
            duplicate.sendMessage(SignalingMessage.join("room-d", "send"));
            assertThatThrownBy(() -> duplicate.awaitPeerReady(3_000))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("Signaling error");
        } finally {
            duplicate.closeBlocking();
        }
    }

    private SignalingClient connect() throws Exception {
        SignalingClient c = new SignalingClient(URI.create("ws://localhost:" + port));
        c.connectBlocking();
        return c;
    }
}
