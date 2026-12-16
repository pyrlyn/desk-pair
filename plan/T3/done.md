# T3. Done (pending PR merge)

- `packages/transport-macos`: handshake codec, Security.framework P-256 sign/ECDH, stream cipher, TCP listen/connect, Bonjour publish stub, `FileTrustStore`, Client wiring.
- ADR-001 documents transport choices and follow-ups (Bonjour browse, stronger cipher, Keychain keys).

Check: `./gradlew check :apps:client-macos:assembleApp --no-build-cache --no-configuration-cache` on branch head (see PR).