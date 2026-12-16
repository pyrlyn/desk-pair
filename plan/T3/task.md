---
status: in progress
priority: P0
complexity: 5
readiness: 85%
agent: Cursor Cloud Agent
---

# T3. Local transport, Bonjour discovery and pairing (M1)

DeskPair needs a real macOS transport before the Agent app can share a desktop. Done means: `packages/transport-macos` exposes a small documented API for discovery, enabling advertisement, opening an authenticated encrypted link, and a persistent client trust store; the Client app lists Bonjour hosts alongside the existing simulated hosts; loopback and single-machine tests prove handshake and trust rules; architecture and trade-offs are recorded before wire-format changes.

## Execution plan

1. Record ADR for transport handshake, identity (P-256 fingerprint as [PeerId]), encryption (ECDH + AES-GCM via Security/CommonCrypto) and Bonjour (`_deskpair._tcp`).
2. `packages/transport-macos`: common handshake codec and tests with injectable test crypto; macOS TCP via Network.framework; discovery browser and listener; `FileTrustStore`.
3. Wire `apps/client-macos`: merge discovered hosts with simulated entries, optional manual address, dynamic host list updates, persistent trust.
4. Verify: `./gradlew check :apps:client-macos:assembleApp --no-build-cache --no-configuration-cache`; macOS arm64 transport loopback tests.

Check: commands above pass; PR stacked on `t2-client-shell` documents head, scenarios, and blocked two-Mac / Lima items.