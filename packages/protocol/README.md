# protocol

Shared Kotlin wire models for DeskPair: version and capability negotiation, messages, error codes, explicit bounds, the frame codec and golden fixtures. No platform, UI or network code.

## Frames

All integers are big-endian.

```
u32 bodyLength | u32 jsonLength | JSON message (UTF-8) | binary payload
bodyLength = 4 + jsonLength + payload size
```

The JSON `type` field names the message. Only `video-frame` (encoded video) and `file-chunk` (file bytes) carry a payload. Limits live in `Bounds`: a frame or message that breaks one is a protocol error, and `FrameReader` stops at the first one, so the connection must be closed.

## Versioning

`ProtocolVersion.CURRENT` is `1.0`. Peers with the same major version talk and use the lower minor version. A minor bump may only add optional fields, or messages that are sent after negotiation confirms the peer knows them. Unknown JSON fields are ignored; unknown message types are errors. Any other change is a major bump.

A wire change updates the golden fixtures in `fixtures/` in the same PR:

```bash
DESKPAIR_RECORD_FIXTURES=1 ./gradlew :packages:protocol:macosArm64Test
```

Review the fixture diff: it is the wire change.

## Session flow

1. Client → `client-hello`. Host → `host-hello`. The host may instead answer `session-end` (`busy`, `incompatible-version`, `protocol-error`).
2. The host's local user approves (`session-accepted`, which carries the session id) or denies (`session-end` `denied`). Unanswered requests expire with `approval-expired`.
3. Capabilities `view`, `control`, `files-to-host` and `files-to-client` are granted one at a time with `capability-changed`, and can be revoked mid-session. The client may ask with `capability-request`. Approval alone grants nothing.
4. Viewing: `display-list`, `select-display`, then `stream-status` (live, or paused with a reason) and `video-frame`. Frames are shown only while the stream is live.
5. Input carries the session id. The host drops input from another session or without `control`. `release-all-input` releases everything held.
6. Files: `file-offer` (name, size) → `file-accept` or `file-decline` → `file-chunk`… → `file-end` (SHA-256) → `file-result`. Either side may `file-cancel`. Only `completed` means the file was published.
7. `ping`/`pong` keep the link alive; either side ends with `session-end`.

## Commands

```bash
./gradlew :packages:protocol:check
```
