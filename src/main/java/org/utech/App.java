package org.utech;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.utech.signaling.SignalingChannel;
import org.utech.signaling.SignalingClient;
import org.utech.signaling.SignalingMessage;
import org.utech.transport.IceAgentRunner;
import org.utech.transport.QuicReceiver;
import org.utech.transport.QuicSender;

import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

/**
 * CLI entry point for a peer (sender or receiver).
 *
 * Usage — sender:
 *   java -jar app.jar --signal ws://localhost:8765 --room demo --role send --file data.bin
 *
 * Usage — receiver:
 *   java -jar app.jar --signal ws://localhost:8765 --room demo --role recv --out received.bin
 *
 * The signaling server must already be running:
 *   java -cp app.jar org.utech.SignalingServerMain [port]
 */
public class App {

    private static final Logger log = LoggerFactory.getLogger(App.class);

    private static final long PEER_TIMEOUT = 60_000;
    private static final long ICE_TIMEOUT  = 30_000;
    private static final long QUIC_TIMEOUT = 120_000;

    public static void main(String[] argv) throws Exception {
        Map<String, String> opts = parseArgs(argv);

        String signal = opts.getOrDefault("signal", "ws://localhost:8765");
        String room   = opts.get("room");
        String role   = opts.get("role");

        if (room == null || role == null) {
            System.err.println("Usage: --signal <ws://host:port> --room <name> --role <send|recv>");
            System.err.println("       [--file <path>]  (required for send)");
            System.err.println("       [--out  <path>]  (optional for recv, default: received.bin)");
            System.exit(1);
        }

        // ── 1. Signaling ────────────────────────────────────────────────────
        SignalingClient sigClient = new SignalingClient(URI.create(signal));
        sigClient.connectBlocking();
        SignalingChannel sig = sigClient;   // program against the interface
        log.info("Connected to signaling server at {}", signal);

        sig.sendMessage(SignalingMessage.join(room, role));
        log.info("Joined room '{}' as '{}'", room, role);

        sig.awaitPeerReady(PEER_TIMEOUT);
        log.info("Both peers in room — starting ICE");

        // ── 2. ICE ──────────────────────────────────────────────────────────
        boolean controlling = "send".equals(role);
        IceAgentRunner ice = new IceAgentRunner(controlling);
        ice.init();

        sig.sendMessage(SignalingMessage.iceInfo(
                ice.getLocalUfrag(),
                ice.getLocalPassword(),
                ice.getLocalCandidateInfos()));
        log.info("ICE_INFO sent ({} candidates)", ice.getLocalCandidateInfos().size());

        SignalingMessage remoteIce = sig.awaitIceInfo(PEER_TIMEOUT);
        log.info("Remote ICE_INFO received ({} candidates)", remoteIce.candidates.size());

        ice.applyRemote(remoteIce);
        IceAgentRunner.IceResult iceResult = ice.startAndWait(ICE_TIMEOUT);
        log.info("ICE done — remote addr: {}", iceResult.remoteAddr());

        // ── 3. QUIC ─────────────────────────────────────────────────────────
        if ("recv".equals(role)) {
            Path outPath = Paths.get(opts.getOrDefault("out", "received.bin"));

            try (QuicReceiver receiver = new QuicReceiver(outPath)) {
                receiver.startServer(iceResult.appSocket());
                sig.sendMessage(SignalingMessage.quicReady());
                log.info("QUIC_READY sent");

                long bytes = receiver.awaitDone(QUIC_TIMEOUT);
                log.info("Done. {} bytes received → {}", bytes, outPath.toAbsolutePath());
            }

        } else {
            String filePath = opts.get("file");
            if (filePath == null) {
                System.err.println("--file is required for --role send");
                System.exit(1);
            }

            sig.awaitQuicReady(PEER_TIMEOUT);
            log.info("QUIC_READY received — connecting to {}", iceResult.remoteAddr());

            Path file  = Paths.get(filePath);
            long bytes = QuicSender.send(iceResult.appSocket(), iceResult.remoteAddr(), file);
            log.info("Done. {} bytes sent from {}", bytes, file.toAbsolutePath());
        }

        sigClient.closeBlocking();
    }

    private static Map<String, String> parseArgs(String[] args) {
        Map<String, String> opts = new HashMap<>();
        for (int i = 0; i < args.length - 1; i++) {
            if (args[i].startsWith("--")) {
                opts.put(args[i].substring(2), args[i + 1]);
                i++;
            }
        }
        return opts;
    }
}
