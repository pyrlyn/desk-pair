# Roadmap

Approved work not yet in `plan/`.

- Stronger transport cipher (AES-GCM via CommonCrypto) and Keychain-backed long-term keys.
- Loopback / live handshake test enabled after SecKey `NSDictionary` interop is fixed (see T3 PR notes).
- Two-Mac acceptance with the Agent on an isolated LAN, including denial, incompatible version, link loss and revoked access (M5). Blocked until a second authorized Mac is available; T4 proved the flow with a Lume VM (`docs/lume-acceptance.md`) but did not run an incompatible version or a link break during a transfer live.
