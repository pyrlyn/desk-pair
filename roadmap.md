# Roadmap

Approved work not yet in `plan/`.

- App shells for Agent and Client, once the UI framework is decided.
- `packages/transport-macos`: Bonjour discovery and an authenticated, encrypted local transport with explicit pairing (M1).
- Client: host list, pairing prompt with host identity, active session, error and disconnect reasons; refuse a changed host identity (M1).
- Client: one selected display with correct aspect ratio, separate view-only and control states, no stale frame shown as live (M2).
- Client: mouse and keyboard mapping through scale, Retina, letterboxing and display change; release held input on focus or session loss (M3).
- `packages/files` and Client file transfer in both directions with progress, cancel, collision and low-space outcomes (M4).
- Two-Mac acceptance with the Agent on an isolated LAN, including denial, incompatible version, link loss and revoked access (M5). Blocked until a second authorized Mac is available.
