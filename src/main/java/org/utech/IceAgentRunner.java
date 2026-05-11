package org.utech;

import org.ice4j.Transport;
import org.ice4j.TransportAddress;
import org.ice4j.ice.*;
import org.ice4j.ice.harvest.StunCandidateHarvester;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class IceAgentRunner {

    private static final Logger log = LoggerFactory.getLogger(IceAgentRunner.class);

    private static final String STREAM_NAME = "data";
    private static final String STUN_HOST   = "stun.l.google.com";
    private static final int    STUN_PORT   = 19302;

    private final boolean controlling;
    private Agent agent;
    private Component component;

    public record IceResult(DatagramSocket appSocket, InetSocketAddress remoteAddr) {}

    public IceAgentRunner(boolean controlling) {
        this.controlling = controlling;
    }

    /**
     * Creates the agent, adds the STUN harvester, gathers local candidates.
     * Gathering is triggered synchronously inside createComponent.
     */
    public void init() throws Exception {
        agent = new Agent();
        agent.setControlling(controlling);

        TransportAddress stunAddr = new TransportAddress(STUN_HOST, STUN_PORT, Transport.UDP);
        agent.addCandidateHarvester(new StunCandidateHarvester(stunAddr));

        IceMediaStream stream = agent.createMediaStream(STREAM_NAME);
        // createComponent allocates all local candidates (host + srflx via STUN)
        component = agent.createComponent(stream, 5000, 5000, 6000);

        log.info("ICE gathering done — {} local candidates:", component.getLocalCandidates().size());
        for (LocalCandidate c : component.getLocalCandidates()) {
            log.info("  [{}] {}:{}", c.getType(),
                    c.getTransportAddress().getAddress().getHostAddress(),
                    c.getTransportAddress().getPort());
        }
    }

    public String getLocalUfrag() {
        return agent.getLocalUfrag();
    }

    public String getLocalPassword() {
        return agent.getLocalPassword();
    }

    public List<CandidateInfo> getLocalCandidateInfos() {
        List<CandidateInfo> infos = new ArrayList<>();
        for (LocalCandidate c : component.getLocalCandidates()) {
            CandidateInfo info = new CandidateInfo();
            info.foundation = c.getFoundation();
            info.component  = c.getParentComponent().getComponentID();
            info.transport  = "udp";
            info.priority   = c.getPriority();
            info.ip         = c.getTransportAddress().getAddress().getHostAddress();
            info.port       = c.getTransportAddress().getPort();
            info.type       = typeString(c.getType());
            if (c.getRelatedAddress() != null) {
                info.relAddr = c.getRelatedAddress().getAddress().getHostAddress();
                info.relPort = c.getRelatedAddress().getPort();
            }
            infos.add(info);
        }
        return infos;
    }

    public void applyRemote(SignalingMessage iceInfo) throws Exception {
        IceMediaStream stream = agent.getStream(STREAM_NAME);
        stream.setRemoteUfrag(iceInfo.ufrag);
        stream.setRemotePassword(iceInfo.pwd);

        for (CandidateInfo c : iceInfo.candidates) {
            TransportAddress addr = new TransportAddress(c.ip, c.port, Transport.UDP);
            // related candidate (base for srflx/relay) is not needed for connectivity checks
            RemoteCandidate rc = new RemoteCandidate(
                    addr, component, typeEnum(c.type), c.foundation, c.priority, null);
            component.addRemoteCandidate(rc);
        }
        log.info("Applied {} remote candidates", iceInfo.candidates.size());
    }

    /**
     * Starts connectivity checks and blocks until ICE reaches COMPLETED (or times out).
     *
     * @return IceResult with the app-level DatagramSocket (non-STUN traffic only)
     *         and the remote transport address from the selected pair
     */
    public IceResult startAndWait(long timeoutMs) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean failed = new AtomicBoolean(false);

        agent.addStateChangeListener(evt -> {
            IceProcessingState state = (IceProcessingState) evt.getNewValue();
            log.info("ICE state → {}", state);
            if (state == IceProcessingState.COMPLETED || state == IceProcessingState.TERMINATED) {
                done.countDown();
            } else if (state == IceProcessingState.FAILED) {
                failed.set(true);
                done.countDown();
            }
        });

        agent.startConnectivityEstablishment();

        if (!done.await(timeoutMs, TimeUnit.MILLISECONDS)) {
            throw new RuntimeException("ICE timed out after " + timeoutMs + " ms");
        }
        if (failed.get()) {
            throw new RuntimeException("ICE FAILED — no valid candidate pair found");
        }

        CandidatePair selected = component.getSelectedPair();
        String remoteIp   = selected.getRemoteCandidate().getTransportAddress().getAddress().getHostAddress();
        int    remotePort = selected.getRemoteCandidate().getTransportAddress().getPort();
        String localIp    = selected.getLocalCandidate().getTransportAddress().getAddress().getHostAddress();
        int    localPort  = selected.getLocalCandidate().getTransportAddress().getPort();

        log.info("ICE COMPLETED — selected pair: {}:{} <-> {}:{}  (remote type: {})",
                localIp, localPort, remoteIp, remotePort,
                selected.getRemoteCandidate().getType());

        // component.getSocket() returns a MultiplexingDatagramSocket that delivers
        // only non-STUN packets — safe to hand directly to QUIC layer.
        DatagramSocket appSocket = component.getSocket();
        InetSocketAddress remoteAddr = new InetSocketAddress(remoteIp, remotePort);
        return new IceResult(appSocket, remoteAddr);
    }

    private String typeString(CandidateType type) {
        return switch (type) {
            case SERVER_REFLEXIVE_CANDIDATE -> "srflx";
            case RELAYED_CANDIDATE          -> "relay";
            case PEER_REFLEXIVE_CANDIDATE   -> "prflx";
            default                         -> "host";
        };
    }

    private CandidateType typeEnum(String s) {
        return switch (s) {
            case "srflx" -> CandidateType.SERVER_REFLEXIVE_CANDIDATE;
            case "relay" -> CandidateType.RELAYED_CANDIDATE;
            case "prflx" -> CandidateType.PEER_REFLEXIVE_CANDIDATE;
            default      -> CandidateType.HOST_CANDIDATE;
        };
    }
}
