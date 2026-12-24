# session

Shared Kotlin session logic for DeskPair: client and host state machines, identity and capability rules, keep-alive timing and a fake transport. No AppKit, UI framework or network code.

## API

- `ClientMachine` and `HostMachine` are pure state machines. The app feeds them events (connected, message, tick, user actions) and carries out the returned `Effect`s: send, close, inject input, release held input, pass a frame or file message on.
- `TrustStore` keeps the client's pairings under the key the user chose the host by. A different authenticated key under a known pairing ends with `IdentityChanged` and never replaces the pairing silently.
- `Connection` is the transport contract. `FakeTransport` provides in-memory connections for tests and for app work before `packages/transport-macos` exists.

## Guarantees the tests pin

- Approval grants nothing; each capability is granted separately and can be revoked.
- Without `control` the client builds no input and the host injects none. Input from an old session is dropped.
- Revoked control, a lost or silent link, and the end of a session all release held input on the host.
- The client shows frames only while the stream for the selected display is live.
- A bad or incompatible hello drops only that connection; the host keeps advertising.
- A connection whose hello does not arrive within the silence limit is closed: the host frees its connection slot, and the client stops connecting. Switching sharing off also closes such a connection.
- Broken framing (`onProtocolViolation`) ends the session like any other protocol error and releases held input on the host.

Fake transport tests are simulations. They do not prove discovery, encryption or behaviour on a real LAN.

## Commands

```bash
./gradlew :packages:session:check
```
