# transport-macos

Local discovery and authenticated encrypted transport for DeskPair (M1). Both Agent and Client call this package; shared session logic stays in `packages/session`.

The package has two sides with one API and one handshake in `commonMain`. The directory keeps its old name.

| | `macosArm64` | `jvm` (Agent for Windows and Linux) |
| --- | --- | --- |
| Discovery | Bonjour through `NSNetService` | JmDNS |
| Cryptography | Security.framework wrapper | `java.security`, `javax.crypto` |
| Sockets | POSIX | `java.net` |

## API

| Type | Role |
| --- | --- |
| `TransportIdentity` | Long-term P-256 key and derived [`PeerId`]; load or create under Application Support. |
| `HostEndpoint` | Listen on TCP, publish Bonjour `_deskpair._tcp` while advertising is enabled, accept one client, return a session [`Connection`]. |
| `ClientEndpoint` | Browse Bonjour, connect by discovered or manual `host:port`, run the handshake, return [`Connection`]. |
| `FileTrustStore` | Persistent [`TrustStore`] for pairing pins. |
| `DiscoveredHost` | Hint for the UI: display name, Bonjour key, resolver endpoint. |

See [ADR-001](docs/ADR-001-local-transport.md) for handshake bytes and [security-wrapper.md](docs/security-wrapper.md) for the Security.framework bridge (why it exists, ownership, errors).

## Enable and disable (Agent)

```kotlin
host.setAdvertising(true)  // NWListener + Bonjour publish
host.setAdvertising(false) // stop publish, refuse new TCP; existing session closed by app
```

## Client discovery

```kotlin
discovery.start() // emits DiscoveredHost list on each browse update
ClientEndpoint.connect(discovered, identity) // suspend until handshake completes
```

Manual entry when Bonjour is blocked: `ManualTarget(host, port)` with the same handshake.

## Test

```bash
./gradlew :packages:transport-macos:check
```

- `commonTest`: handshake codec and signatures with fixed test keys (simulation).
- `macosArm64Test`: loopback TCP on `127.0.0.1:9847` — handshake, approved pairing, rejection, and identity-change refusal (`HostEndpoint` + in-process `HostMachine` as Agent stand-in; **single-machine loopback evidence**).
- `jvmTest`: the JVM side over loopback TCP.

## Limitations (T3)

- Long-term keys live in Application Support JSON, not Keychain.
- No TLS; AES-GCM after explicit ECDH handshake.
- Agent app shell is not in this package; loopback tests use a minimal accept loop.
- Two physical Macs / Lima VM Bonjour paths are verified outside unit tests and labeled in PR notes.