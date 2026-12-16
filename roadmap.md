# Roadmap

Approved work not yet in `plan/`.

- Agent app shell (Agent work stream).
- Bonjour browse in `HostDiscovery` (NSNetServiceBrowser delegate interop; publish works, browse is stubbed in T3).
- Stronger transport cipher (AES-GCM via CommonCrypto) and Keychain-backed long-term keys.
- Loopback / live handshake test enabled after SecKey `NSDictionary` interop is fixed (see T3 PR notes).
- Agent: wire `HostEndpoint` into a runnable app and approve/deny pairing UI (M1).
- Client: one selected display with correct aspect ratio, separate view-only and control states, no stale frame shown as live (M2).
- Client: mouse and keyboard mapping through scale, Retina, letterboxing and display change; release held input on focus or session loss (M3).
- `packages/files` and Client file transfer in both directions with progress, cancel, collision and low-space outcomes (M4).
- Two-Mac acceptance with the Agent on an isolated LAN, including denial, incompatible version, link loss and revoked access (M5). Blocked until a second authorized Mac is available.
