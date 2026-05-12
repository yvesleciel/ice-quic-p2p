# Architecture — ice-quic-p2p

This document describes the architecture of the **ice-quic-p2p** project.
It is a living document and will evolve with the implementation.

The objective (per the README) is a **data-only peer-to-peer transport** built
by composing **ICE** (NAT traversal) and **QUIC** (transport), outside of
WebRTC, for non-browser environments.

---

## Versions

| Version | Goal | Deliverable |
|---|---|---|
| **V1** | Validate the ICE + QUIC composition | A **Java CLI application** that transfers bytes between two peers using ICE for connectivity and QUIC for transport |
| **V2** | Make the approach reusable | Extract a clean **Java P2P transport API** (library) from V1, with tests and javadoc |

V1 is the current focus. V2 starts only once V1 demonstrably works.

```
docs/diagrams/04-roadmap.mmd
```

---

## Diagrams

Diagrams are kept as standalone Mermaid files under `docs/diagrams/`. They
can be viewed with the IntelliJ Mermaid plugin, on github.com (open the
`.mmd` file directly), or pasted into the Mermaid Live Editor
(`https://mermaid.live`).

| # | File | Shows |
|---|---|---|
| 1 | [`diagrams/01-system-overview.mmd`](diagrams/01-system-overview.mmd) | Two peers, signaling server, STUN; data path is the ICE-negotiated UDP socket carrying QUIC |
| 2 | [`diagrams/02-v1-flow-sequence.mmd`](diagrams/02-v1-flow-sequence.mmd) | Full V1 sequence: signaling → ICE candidate exchange → connectivity checks → QUIC handshake → bytes transfer |
| 3 | [`diagrams/03-v1-modules.mmd`](diagrams/03-v1-modules.mmd) | V1 Java classes and their relationships |
| 4 | [`diagrams/04-roadmap.mmd`](diagrams/04-roadmap.mmd) | V1 → V2 roadmap |

---

## V1 — CLI app (ICE + QUIC + bytes transfer)

### Scope

Two CLI processes joined by a `--room` identifier:

- The **sender** reads a file and pushes its bytes to the receiver.
- The **receiver** writes received bytes to a file on disk.

The code path is: signaling join → ICE gathering → ICE info exchange →
ICE connectivity → QUIC 1-RTT handshake → QUIC stream transfer → close.

### V1 tech choices (the simplest things that work)

| Concern | Choice | Why |
|---|---|---|
| ICE | [`org.jitsi:ice4j`](https://github.com/jitsi/ice4j) | The de-facto Java ICE library; user-specified |
| QUIC | [`tech.kwik:kwik`](https://github.com/ptrd/kwik) | Pure Java QUIC client + server, no native deps |
| Signaling transport | [`org.java-websocket:Java-WebSocket`](https://github.com/TooTallNate/Java-WebSocket) | Tiny, gives both client and server APIs |
| JSON | Jackson (`jackson-databind`) | Standard, no surprises |
| CLI parsing | Manual (`String[] args`) | One screen of code, no extra dep for V1 |
| Logging | SLF4J + `slf4j-simple` | Standard, no config file needed |
| Build | Maven (already in place) | — |

### Signaling protocol (V1)

JSON over WebSocket, one message per text frame, `type` discriminator.
The signaling server is **dumb**: it relays `ICE_INFO` between the two peers
of a room without parsing it.

Client → Server:

```json
{ "type": "JOIN", "room": "demo", "role": "send" }
```

```json
{
  "type": "ICE_INFO",
  "ufrag": "abcd1234",
  "pwd":   "ef56gh78ij90klmn",
  "candidates": [
    {
      "foundation": "1",
      "component":  1,
      "transport":  "udp",
      "priority":   2130706431,
      "ip":         "192.168.1.42",
      "port":       54321,
      "type":       "host",
      "relAddr":    null,
      "relPort":    null
    }
  ]
}
```

Server → Client:

- `{ "type": "PEER_READY" }` — both peers have joined.
- `ICE_INFO` — relayed verbatim from the other peer.
- `{ "type": "ERROR", "reason": "..." }` — room full / bad message.

Constraints: one room = exactly one pair; the third joiner gets `ERROR`.

### V1 module layout

See [`diagrams/03-v1-modules.mmd`](diagrams/03-v1-modules.mmd).

| Class | Responsibility |
|---|---|
| `App` | CLI parsing, orchestrates the peer flow |
| `SignalingClient` | Connects to server, sends/receives `SignalingMessage` JSON |
| `SignalingMessage` | Tagged union: `JOIN`, `PEER_READY`, `ICE_INFO`, `ERROR` |
| `IceAgentRunner` | Builds `org.ice4j.ice.Agent`, gathers, applies remote, awaits state |
| `CandidateCodec` | Serialize local ice4j candidates to JSON, parse remote |
| `QuicTransport` | Wraps Kwik client + server using the ICE-negotiated socket |
| `SignalingServer` | WebSocket server, accepts peers |
| `Room` | Holds 2 peer connections, relays messages between them |
| `SignalingServerMain` | Server `main` entry point (separate from `App`) |

The signaling server lives in the same Maven artifact as the peer for V1
(extra `main` class). Splitting into a dedicated module is V2 work.

### V1 sequence

See [`diagrams/02-v1-flow-sequence.mmd`](diagrams/02-v1-flow-sequence.mmd).

Definition of done for V1:

1. `mvn package` produces a runnable jar.
2. Three terminals: signaling server, peer A (`--role send --file in.bin`),
   peer B (`--role recv --out out.bin`).
3. ICE reaches `COMPLETED` on both sides; selected pair is logged.
4. QUIC handshake completes.
5. `out.bin` matches `in.bin` byte-for-byte (sha256 check).

### Known V1 integration challenges

- **Socket sharing between ICE and QUIC.** Once ICE is `COMPLETED`,
  ice4j keeps the underlying `DatagramSocket` and continues sending
  consent freshness. QUIC must run on that same socket, so we will use
  ice4j's multiplexing support to demux STUN packets from QUIC packets.
  This is the trickiest piece of V1 and may force adjustments to
  `IceAgentRunner` / `QuicTransport`.
- **Roles vs ICE controlling/controlled.** Sender will be ICE-controlling
  and QUIC client; receiver controlled and QUIC server. Symmetric for
  simplicity; revisit if it constrains future use cases.
- **TLS for QUIC.** Requires a cert. V1 will use a self-signed cert
  generated at startup; the QUIC client will skip cert validation
  (PoC only).

### Out of scope for V1

- TURN servers and credentials — V1 expects host or server-reflexive
  candidates to be enough for a working pair.
- ICE restarts.
- Multi-stream / multiplexed file transfers.
- Any public API surface.

---

## V2 — API extraction

Once V1 works end-to-end, V2 extracts a Java library from it.

Anticipated shape (subject to change after V1 lessons):

```java
P2pTransport transport = P2pTransport.builder()
    .signaling(URI.create("wss://signal.example/"))
    .stun("stun.l.google.com", 19302)
    .build();

P2pConnection conn = transport.connect("room-id");      // sender side
P2pConnection conn = transport.accept("room-id");       // receiver side

try (OutputStream out = conn.openStream()) { ... }
```

V2 work items (rough):

- Module split: `core/` (the API) and `cli/` (depends on `core/`).
- Stable package structure and javadoc.
- Unit tests on the protocol layer + integration tests with two in-process
  peers.
- Decide what is configurable (STUN/TURN, timeouts, ALPN, …).

V2 is intentionally not designed in detail here — premature.

---

## Open questions to revisit during V1

- Exact Kwik APIs for sharing an externally-owned `DatagramSocket`.
- How ice4j exposes the selected socket and whether its multiplexing
  filter is suitable for QUIC.
- Whether `Agent.setNominationStrategy` defaults are appropriate.
- File transfer framing on the QUIC stream (raw bytes vs length-prefixed).

These will be answered by writing code, not by more design.
