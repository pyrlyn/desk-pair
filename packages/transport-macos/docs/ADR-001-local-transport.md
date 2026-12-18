---
title: "ADR-001: macOS local transport (M1)"
tags:
  - desk-pair
  - adr
---

# ADR-001: macOS local transport (M1)

## Status

Accepted for T3.

## Context

DeskPair sessions run over the local network without Internet access. Discovery names and Bonjour records are hints only; the session layer trusts only the authenticated [PeerId] from the transport. We must encrypt traffic and prove possession of a long-term key before the shared `ClientHello` / `HostHello` exchange.

Constraints:

- No new third-party cryptography libraries; use Apple frameworks through a **first-party ObjC/C bridge** (see [[security-wrapper]]) because Kotlin/Native cannot pass `NSDictionary` into `SecKey*` APIs without `ClassCastException`.
- Keep the public API behind the existing [`Connection`] contract in `packages/session` so fake-transport tests stay valid.
- Refuse silent identity change; client pins pairings in a persistent trust store keyed by how the user picked the host.

## Decision

### Discovery

- Bonjour service type `_deskpair._tcp` (already declared in the Client `Info.plist`).
- The host advertises only while the Agent user enables sharing (API: `HostEndpoint.setAdvertising(enabled)`).
- TXT record `ver=1` for forward-compatible clients. Instance name is a display hint; identity comes from the handshake.

### Identity

- Long-term **P-256** key pair per app install, stored under the app’s Application Support directory as PEM-like JSON (not the macOS Keychain in T3; Keychain integration is a follow-up for harder theft resistance).
- **PeerId** = lowercase hex **SHA-256** of the **65-byte uncompressed SEC1 public point** (0x04 || X || Y), matching [`packages/protocol` Identity.kt].
- Device display name comes from `NSHost.currentHost().localizedName` and is a hint in the handshake only.

### Wire handshake (before session frames)

1. **TCP** on port **9847** via BSD sockets (`posix`); Bonjour publish uses `NSNetService`.
2. Plaintext **transport handshake** (version 1):
   - Client sends `ClientHello`: peer id, name, ephemeral P-256 public key, ECDSA signature.
   - Server sends `ServerHello`: same fields; signature covers both ephemeral public keys and both peer ids.
   - Each side verifies the other’s signature with the long-term public key implied by `PeerId`.
3. **ECDH** (`SecKeyCopyKeyExchangeResult`, algorithm `ecdhKeyExchangeStandard`) on the ephemeral keys → 32-byte shared secret.
4. **Stream encryption** on all following bytes (length-prefixed frames; monotonic counter mixed into a SHA-256 keystream — see `StreamCipher` in T3).

This is **not TLS**. T3 uses `DPTransportSecurity` (Security.framework) for P-256 sign/verify/ECDH and a small in-repo SHA-256 keystream (`StreamCipher`). **Trade-off:** weaker than AES-GCM until a follow-up; acceptable for early M1 on a dedicated LAN port.

### Trust store

- Client: JSON file in Application Support mapping discovery/manual **keys** → pinned `PeerId` ([`TrustStore`] contract in session).
- `forget(key)` removes a pin; identity mismatch uses session `IdentityChanged` (already tested on fake transport).

### Manual address

- Optional `manual:host:port` target when Bonjour is blocked; same handshake and trust rules.

## Consequences

- Agent and Client both depend on `packages/transport-macos` for keys, listen/connect, and discovery.
- Loopback tests on one Mac validate crypto and framing; Lima VM / second Mac proves Bonjour across subnets and TCC-gated features separately.
- A future ADR may move long-term keys to Keychain and/or upgrade to Network.framework TLS 1.3 with custom peer verification if audit requirements demand it.

[`Connection`]: ../../session/src/commonMain/kotlin/dev/pyrlyn/deskpair/session/Transport.kt
[`PeerId`]: ../../protocol/src/commonMain/kotlin/dev/pyrlyn/deskpair/protocol/Identity.kt
[`TrustStore`]: ../../session/src/commonMain/kotlin/dev/pyrlyn/deskpair/session/TrustStore.kt