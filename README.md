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
- Selects a valid network path (direct or relayed)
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

## Quick Start (Conceptual)

This is a PoC. The CLI is the main entry point for validation.

```bash
# Build
mvn package

# Send
p2p --role send --signal https://signal.example.com --room demo --file ./data.bin

# Receive
p2p --role recv --signal https://signal.example.com --room demo
```

---

## Architecture (High-level)

```text

+-------------+        Signaling        +-------------+
|   Peer A    | <--------------------> |   Peer B    |
|             |                        |             |
|  ICE Agent  | <--- connectivity ---> |  ICE Agent  |
|             |                        |             |
|  QUIC       | <--- data transport -->|  QUIC       |
+-------------+                        +-------------+

```

- A minimal signaling service is used only to exchange ICE information.
- Once ICE connectivity is established, QUIC is used directly for data transfer.

---

## CLI Proof-of-Concept

The project includes a simple command-line interface to validate the approach.

Example usage (conceptual):

```
# Peer A

p2p --role send
--signal https://signal.example.com
--room demo
--file ./data.bin

# Peer B

p2p --role recv
--signal https://signal.example.com
--room demo
```

The CLI outputs logs describing:
- ICE gathering and selected candidate pair
- Connection type (direct / relayed)
- QUIC handshake status
- Data transfer metrics

---

## Technology Choices

- **Java** as the primary implementation language
- Existing ICE and QUIC libraries (no reimplementation at this stage)
- Minimal signaling layer (WebSocket or equivalent)

Platform-specific concerns (server, Android, etc.) are treated as **implementation details**, not API concepts.

---

## Project Structure (Planned)

```text
src/
  main/java/        Core implementation
  test/java/        Tests and local experiments
```

---

## Project Status

WIP: **Early prototype / experimental**

This project is under active exploration.  
The design and structure are expected to evolve based on implementation feedback.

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
It is **not production-ready**.
