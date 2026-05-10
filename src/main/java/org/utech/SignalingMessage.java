package org.utech;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class SignalingMessage {

    public String type;
    public String room;
    public String role;
    public String ufrag;
    public String pwd;
    public List<CandidateInfo> candidates;
    public Integer quicPort;
    public String reason;

    public static SignalingMessage join(String room, String role) {
        SignalingMessage m = new SignalingMessage();
        m.type = "JOIN";
        m.room = room;
        m.role = role;
        return m;
    }

    public static SignalingMessage peerReady() {
        SignalingMessage m = new SignalingMessage();
        m.type = "PEER_READY";
        return m;
    }

    public static SignalingMessage iceInfo(String ufrag, String pwd, List<CandidateInfo> candidates) {
        SignalingMessage m = new SignalingMessage();
        m.type = "ICE_INFO";
        m.ufrag = ufrag;
        m.pwd = pwd;
        m.candidates = candidates;
        return m;
    }

    public static SignalingMessage quicReady(int port) {
        SignalingMessage m = new SignalingMessage();
        m.type = "QUIC_READY";
        m.quicPort = port;
        return m;
    }

    public static SignalingMessage error(String reason) {
        SignalingMessage m = new SignalingMessage();
        m.type = "ERROR";
        m.reason = reason;
        return m;
    }
}
