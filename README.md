# ice-quic-p2p

> A minimal Java proof-of-concept for peer-to-peer data transport using ICE for connectivity and QUIC for transport.

---

## Overview

This project explores a **data-only peer-to-peer transport** for non-browser environments by combining:

- **ICE (Interactive Connectivity Establishment)** for NAT traversal and connectivity establishment
- **QUIC** as the transport protocol for reliable, multiplexed data exchange

The goal is to validate the feasibility and ergonomics of composing ICE and QUIC **outside of WebRTC**, for use cases such as backend agents, edge systems, connected devices, or distributed services.

This repository currently focuses on a **working proof-of-concept**, not on a finalized or generic API.

---

## Requirements

- Java 17+ (recommended)
- Maven 3.8+
- A reachable signaling endpoint (for exchanging ICE information)

---

## Motivation

WebRTC provides a powerful solution for peer-to-peer communication, but it is primarily designed around **media use cases** (audio/video) and browser environments.

In many non-browser contexts, there is a need for:
- peer-to-peer **data-only** transport
- NAT traversal
- secure, modern transport primitives
- minimal dependencies on media stacks or browser APIs

This project investigates whether **ICE + QUIC** can serve as a reusable foundation for such scenarios.

---

## Scope (V1)

The initial scope of this project is intentionally limited.

### What this project does
- Establishes a peer-to-peer connection using ICE
- Selects a valid network path through ICE candidate negotiation
- Uses QUIC over the selected ICE path
- Transfers arbitrary binary data between two peers
- Demonstrates the approach via a simple CLI

### What this project does NOT aim to do (yet)
- No media (audio/video)
- No mesh or multi-peer topology
- No advanced abstractions or public API design
- No performance optimization beyond correctness
- No production guarantees

---

## Current Prototype Status

The proof-of-concept is **functional** on local and LAN environments.
The following milestones have been validated end-to-end:

### Validated ✓

| Milestone | Detail |
|---|---|
| ICE candidate gathering | Host and server-reflexive (srflx) candidates via STUN |
| ICE connectivity establishment | Full STUN binding request/response cycle |
| Selected candidate pair | Nominated pair logged (local ↔ remote, type, addresses) |
| QUIC handshake | Successful QUIC handshake using the configured ALPN (`p2p`) |
| Binary file transfer | Arbitrary bytes over a QUIC stream |
| Shared socket architecture | QUIC and ICE share the same UDP socket and port |
| STUN/QUIC demultiplexing | ice4j's `MultiplexingDatagramSocket` separates STUN keepalives from QUIC traffic transparently |

### Current Limitations

| Limitation | Impact |
|---|---|
| **LAN / same-host only** | Only validated on the same machine or same local network |
| **No TURN support** | Connections fail if both peers are behind symmetric NAT |
| **Symmetric NAT not validated** | Real-world internet traversal untested |
| **Experimental sender-side proxy** | Kwik's client API does not support socket injection; an in-process UDP loopback bridge is used as a workaround |
| **Security: no cert validation** | Client disables TLS certificate verification (PoC only — see Security Notice) |
| **No ICE restart** | Connection recovery after network change not implemented |
| **No error recovery** | Timeouts result in process exit, no retry logic |
| **No tests** | No unit or integration test suite yet |
| **No API** | All logic in a flat package; no reusable library surface |

---

## Architecture

### High-level topology

```
+-------------+        Signaling        +-------------+
|   Peer A    | <--------------------> |   Peer B    |
|             |                        |             |
|  ICE Agent  | <--- connectivity ---> |  ICE Agent  |
|             |         (UDP)          |             |
|  QUIC       | <--- data transport -->|  QUIC       |
+-------------+   (same UDP socket)    +-------------+
```

- A minimal signaling service is used only to exchange ICE information.
- Once ICE selects a candidate pair, **QUIC runs on the same UDP socket** as ICE.
- ICE continues sending STUN keepalives on that socket to maintain NAT mappings.

### Shared socket and demultiplexing

The key design insight: ICE and QUIC must share the same UDP socket so that
NAT hole-punching established by ICE is also valid for QUIC traffic.

```
                        Incoming UDP packet on ICE port
                                      │
                                      ▼
                          ┌─── STUN packet? ───┐
                          │                     │
                         yes                    no
                          │                     │
                          ▼                     ▼
                  ice4j STUN stack       Application layer
                  (keepalives,           (QUIC packets →
                   consent checks)        Kwik server)
```

ice4j's `MultiplexingDatagramSocket` performs this split transparently.
QUIC packets pass through as opaque bytes; ice4j never inspects them.

### Sender-side: local UDP proxy

The Kwik QUIC client API does not currently support injecting an external socket.
A lightweight in-process UDP bridge (`IceQuicProxy`) is used as a workaround:

```
Kwik client ──► loopback:proxyPort ──► IceQuicProxy ──► iceSocket ──► receiver:ICE_PORT
            ◄──                    ◄──             ◄──          ◄──
```

From the network's perspective, QUIC packets travel between the ICE-selected ports.
The loopback proxy is an internal implementation detail invisible to the remote peer.

This has currently been validated in local/LAN host-candidate scenarios only.

---

## Quick Start

```bash
# Build
mvn package

# Terminal 1 — signaling server
java -cp target/ice-quic-p2p-1.0-SNAPSHOT-shaded.jar org.utech.SignalingServerMain

# Terminal 2 — receiver
java -jar target/ice-quic-p2p-1.0-SNAPSHOT-shaded.jar \
  --signal ws://localhost:8765 --room demo --role recv --out received.bin

# Terminal 3 — sender
java -jar target/ice-quic-p2p-1.0-SNAPSHOT-shaded.jar \
  --signal ws://localhost:8765 --room demo --role send --file data.bin
```

---

## CLI Proof-of-Concept

The project includes a simple command-line interface to validate the approach.

```
# Peer A (sender)
p2p --role send
    --signal https://signal.example.com
    --room   demo
    --file   ./data.bin

# Peer B (receiver)
p2p --role recv
    --signal https://signal.example.com
    --room   demo
    --out    ./received.bin
```

The CLI outputs logs describing:
- ICE gathering and selected candidate pair
- Connection type (direct / relayed)
- QUIC handshake status
- Data transfer metrics

---

## Known Technical Challenges

These are open engineering problems to be solved before V1 can be considered complete:

1. **TURN integration** — Relayed candidates are not yet harvested. Without TURN,
   connectivity fails between peers on symmetric NATs (common in enterprise and mobile networks).

2. **Sender-side socket injection** — The current loopback proxy (`IceQuicProxy`) is a
   pragmatic workaround. The correct long-term solution is for the Kwik QUIC client to
   accept an external `DatagramSocket` or `DatagramChannel`, eliminating the proxy entirely.

3. **ICE consent freshness and connection liveness** — For long-lived sessions, ICE must
   remain active enough to preserve consent checks and NAT bindings while QUIC traffic flows
   over the same path. The interaction between ice4j's ongoing keepalive mechanism and an
   active Kwik QUIC session has not yet been validated under sustained load or over time.

4. **ICE restart** — If the network path changes (e.g., Wi-Fi → cellular),
   ICE must be able to restart and renegotiate a new candidate pair without dropping the QUIC session.

5. **Dual-stack IPv4/IPv6** — Candidate prioritization across address families
   needs explicit validation in mixed-stack environments.

---

## Roadmap / Next Steps

### V1 — Complete the working prototype

- [ ] TURN server support (relayed candidates, credential management)
- [ ] Validate across real NAT boundaries (two machines on different networks)
- [ ] ICE restart on network change
- [ ] Proper error handling and retry logic
- [ ] File integrity check (SHA-256 comparison sender / receiver)
- [ ] Replace loopback proxy with direct socket injection if Kwik API allows
- [ ] Structured logging (remove `SysOutLogger` in favour of SLF4J throughout)

### V2 — API extraction

- [ ] Extract a clean Java P2P transport API (`P2pTransport`, `P2pConnection`)
- [ ] Separate Maven modules: `core` (library) and `cli` (demo app)
- [ ] Unit and integration tests
- [ ] Javadoc for all public API surface
- [ ] Stable package structure

---

## Technology Choices

- **Java** as the primary implementation language
- **ice4j** — ICE implementation (Jitsi, Apache 2.0)
- **Kwik** — Pure-Java QUIC client + server (Apache 2.0)
- **Java-WebSocket** — Minimal WebSocket client + server for signaling
- **BouncyCastle** — TLS certificate generation (for the QUIC server)
- Minimal signaling layer (WebSocket)

Platform-specific concerns (server, Android, etc.) are treated as **implementation details**, not API concepts.

---

## Project Structure

```text
src/
  main/java/org/utech/
    App.java                         CLI entry point (peer)
    SignalingServerMain.java         CLI entry point (signaling server)

    signaling/
      SignalingChannel.java          Interface: contract used by App (swappable in V2)
      SignalingClient.java           WebSocket implementation of SignalingChannel
      SignalingServer.java           WebSocket relay server
      SignalingMessage.java          Protocol POJOs (JOIN / PEER_READY / ICE_INFO / QUIC_READY)
      CandidateInfo.java             ICE candidate JSON representation
      Room.java                      Pairs two peers, relays messages

    transport/
      IceAgentRunner.java            ice4j wrapper: gather → check → IceResult
      IceQuicProxy.java              In-process UDP loopback bridge (sender side)
      QuicReceiver.java              Kwik server bound to the ICE socket
      QuicSender.java                Kwik client via IceQuicProxy
      CertUtil.java                  Self-signed TLS certificate generator

  test/java/org/utech/
    SignalingMessageTest.java        JSON roundtrip — all message types
    RoomTest.java                    Room state machine
    IceQuicProxyTest.java            UDP relay: forward / reverse / close
    QuicTransferIntegrationTest.java E2E QUIC transfer over loopback (27B / 1KB / 64KB / SHA-256)
    SignalingClientIntegrationTest.java Full signaling flow against in-process server

docs/
  architecture.md                    Architecture overview
  diagrams/                          Mermaid diagram sources
  how-it-works.md                    Student-friendly explainer
  nlnet-phase2-preparation.md        NLnet Phase 2 preparation document
```

---

## Security Notice

> **This prototype is NOT suitable for production use.**

Current TLS/security posture:

- The QUIC server uses a **self-signed certificate generated at runtime** (ephemeral, not persisted).
- The QUIC client **disables certificate validation** (`noServerCertificateCheck`).
- There is **no peer authentication** — any client that knows the signaling room ID can connect.
- There is **no certificate pinning** or trust-on-first-use mechanism.

These are deliberate simplifications for a proof-of-concept. Addressing them is part of the V2 roadmap.

---

## Project Status

**Early prototype / experimental — V1 in progress**

The core experimental architecture (QUIC traffic over an ICE-maintained UDP path, outside of WebRTC) has been validated
on local and LAN environments. Work is ongoing to validate across real NAT boundaries,
add TURN support, and ultimately extract a clean reusable API.

---

## Future Directions (Non-committal)

Possible directions, depending on findings:
- API extraction and stabilization
- Capability discovery
- Alternative QUIC or ICE implementations
- Edge- and device-oriented use cases
- Feedback to standardization bodies (if applicable)

---

## License

Apache 2.0

---

## Disclaimer

This project is experimental and intended for research and exploration purposes.
It is **not production-ready**. Security hardening, performance optimization,
and production guarantees are explicitly out of scope for the current phase.
