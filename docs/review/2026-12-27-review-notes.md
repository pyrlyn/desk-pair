# Review notes (Dec 27)

Third review pass over `main` at `a97c374`: the protocol (`Wire`, `Bounds`), the transport handshake,
the host session machine (including the hello timeout from #11), file transfers and the agent's
permission guide from #6. No bug that needs a fix PR was found; these are design and robustness
remarks.

## 1. Revoking a files capability does not stop transfers already running

`packages/session/src/commonMain/kotlin/dev/pyrlyn/deskpair/session/HostMachine.kt:148-153,188-196`:
the capability only gates new `FileOffer`s. After the host user revokes `FILES_TO_HOST` (or
`FILES_TO_CLIENT`), chunks of an accepted transfer keep flowing and the file is still published.
Each file was accepted on its own, so this may be intended, but it differs from control and view,
where a revocation takes effect at once. Suggestion: decide, and either cancel the unfinished
transfers of that direction on revoke (an `Effect` the controller maps to
`FileTransfers.cancel`) or say in `docs/agent-permissions.md` that a revocation applies to new offers
only.

## 2. Finished and refused transfers are never dropped

`packages/files/src/commonMain/kotlin/dev/pyrlyn/deskpair/files/FileTransfers.kt:192-198,243-246`:
every offer, including one refused at once (bad name, too large), adds a `Transfer` that stays in the
list for the whole session, and every update copies the list. A peer that sends offers in a loop
grows memory and makes each update slower, and the transfers panel fills with failures. Suggestion:
cap the number of unanswered incoming offers (decline the rest with a new outcome or end the session
as a protocol error) and prune finished entries past a small history.

## 3. The frame reader copies its whole buffer on every read

`packages/protocol/src/commonMain/kotlin/dev/pyrlyn/deskpair/protocol/Wire.kt:94,113`:
`buffer += bytes` and `copyOfRange(start, buffer.size)` copy everything that is buffered on each
`feed`. A large video frame (up to 8 MiB) that arrives in 64 KiB reads is copied over a hundred times,
which is quadratic in the frame size and shows up as CPU and GC load on the client while streaming.
Suggestion: a growable buffer with read and write offsets (compact only when the read offset passes
half the capacity), or keep a list of chunks until a whole frame is present.

**Done:** the reader keeps one growing buffer for the frame that is arriving and copies only new bytes
into it. The streaming measurements on a Mac are still open
([#21](https://github.com/pyrlyn/desk-pair/issues/21)).
