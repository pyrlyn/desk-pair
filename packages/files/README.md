# `packages/files`

File transfer for one DeskPair session, used by both apps. It contains no UI and no network code: it reads and writes protocol messages through the `send` function it is given.

## API

- `FileTransfers(isClient, send, folder, hasher, …)` handles transfers in both directions. Ids are odd on the Client and even on the Agent. Each incoming file waits in `Stage.WAITING_FOR_YOU` until `accept` or `decline`. `transfers` exposes progress, and `cancel` stops a transfer from either side.
- Every failure the receiver can hit ends in `Stage.FAILED` with its reason: a name conflict, low space, a bad hash, a cancel or a lost link. A partial file is never published.
- `FileSource`, `IncomingFile`, `ReceiveFolder` and `Hasher` are the platform seams.
- The macOS implementations are `PosixFileSource` (chunked reads), `DirectoryReceiveFolder` (writes to a hidden part file named with the receiver's pid, then publishes it with `link(2)`, which never replaces a file that appeared under the same name in the meantime; each session start removes part files whose process is gone, so a receiver killed mid-transfer does not block that name) and `CommonCryptoHasher` (SHA-256).

## Tests

```bash
./gradlew :packages:files:macosArm64Test
```

The tests use synthetic data in temporary directories.
