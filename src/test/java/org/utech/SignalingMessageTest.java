package org.utech;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.utech.signaling.CandidateInfo;
import org.utech.signaling.SignalingMessage;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SignalingMessageTest {

    private final ObjectMapper json = new ObjectMapper();

    @Test
    void join_roundtrips_through_json() throws Exception {
        SignalingMessage msg = SignalingMessage.join("demo-room", "send");
        String serialized = json.writeValueAsString(msg);
        SignalingMessage parsed = json.readValue(serialized, SignalingMessage.class);

        assertThat(parsed.type).isEqualTo("JOIN");
        assertThat(parsed.room).isEqualTo("demo-room");
        assertThat(parsed.role).isEqualTo("send");
        assertThat(parsed.ufrag).isNull();
        assertThat(parsed.candidates).isNull();
    }

    @Test
    void peerReady_roundtrips_through_json() throws Exception {
        String serialized = json.writeValueAsString(SignalingMessage.peerReady());
        SignalingMessage parsed = json.readValue(serialized, SignalingMessage.class);

        assertThat(parsed.type).isEqualTo("PEER_READY");
        assertThat(parsed.room).isNull();
    }

    @Test
    void iceInfo_roundtrips_with_candidates() throws Exception {
        CandidateInfo c = new CandidateInfo();
        c.foundation = "1"; c.component = 1; c.transport = "udp";
        c.priority = 2113932031L; c.ip = "192.168.1.10"; c.port = 5000; c.type = "host";

        SignalingMessage msg = SignalingMessage.iceInfo("ufrag123", "pwd456789012345", List.of(c));
        SignalingMessage parsed = json.readValue(json.writeValueAsString(msg), SignalingMessage.class);

        assertThat(parsed.type).isEqualTo("ICE_INFO");
        assertThat(parsed.ufrag).isEqualTo("ufrag123");
        assertThat(parsed.pwd).isEqualTo("pwd456789012345");
        assertThat(parsed.candidates).hasSize(1);

        CandidateInfo pc = parsed.candidates.get(0);
        assertThat(pc.ip).isEqualTo("192.168.1.10");
        assertThat(pc.port).isEqualTo(5000);
        assertThat(pc.type).isEqualTo("host");
        assertThat(pc.relAddr).isNull();
        assertThat(pc.relPort).isNull();
    }

    @Test
    void iceInfo_with_srflx_candidate_preserves_relay_fields() throws Exception {
        CandidateInfo c = new CandidateInfo();
        c.type = "srflx"; c.ip = "203.0.113.5"; c.port = 54321;
        c.relAddr = "192.168.1.10"; c.relPort = 5000;

        SignalingMessage msg = SignalingMessage.iceInfo("u", "p", List.of(c));
        SignalingMessage parsed = json.readValue(json.writeValueAsString(msg), SignalingMessage.class);

        CandidateInfo pc = parsed.candidates.get(0);
        assertThat(pc.relAddr).isEqualTo("192.168.1.10");
        assertThat(pc.relPort).isEqualTo(5000);
    }

    @Test
    void quicReady_roundtrips_without_port() throws Exception {
        String serialized = json.writeValueAsString(SignalingMessage.quicReady());
        SignalingMessage parsed = json.readValue(serialized, SignalingMessage.class);

        assertThat(parsed.type).isEqualTo("QUIC_READY");
        assertThat(parsed.quicPort).isNull();
    }

    @Test
    void error_roundtrips_with_reason() throws Exception {
        SignalingMessage msg = SignalingMessage.error("room full");
        SignalingMessage parsed = json.readValue(json.writeValueAsString(msg), SignalingMessage.class);

        assertThat(parsed.type).isEqualTo("ERROR");
        assertThat(parsed.reason).isEqualTo("room full");
    }

    @Test
    void unknown_fields_are_ignored_on_parse() throws Exception {
        String raw = """
                {"type":"PEER_READY","futureField":"someValue","anotherField":42}
                """;
        SignalingMessage parsed = json.readValue(raw, SignalingMessage.class);
        assertThat(parsed.type).isEqualTo("PEER_READY");
    }
}
