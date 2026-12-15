# Implementation prompt for DeskPair

You are the implementation agent for DeskPair. Read `README.md`, `PLAN.md`, and `native/zig/README.md` before changing code.

Use the local checkout at `~/GitHub/listepo/apps/desk-pair`. If it does not exist, clone `https://github.com/pyrlyn/desk-pair.git` there. If it exists, check that `origin` points to the correct repository and check the worktree status before making changes. Do not overwrite existing work. Use a separate branch or worktree, and start from current `main` with the documentation branch applied if needed.

Build one macOS-only product with two independent apps: **DeskPair Agent**, the visible host, and **DeskPair Client**, the operator's app. Use Kotlin Multiplatform for shared packages and Kotlin/Native for macOS. Both apps must operate over the local network without Internet access. Deliver discovery and approved pairing, a readable desktop viewport, mouse and keyboard control, then user-mediated file drag-and-drop in both directions. Do not introduce a server, cloud account, unattended mode or any other platform. Keep permission handling explicit and honor local revocation and stop controls.

Proceed through M0–M5 in `PLAN.md`. Implement and test each small vertical slice before adding the next. Put shared protocol, session and file logic in separately testable packages. Write no Zig just to scaffold it: use `native/zig/<package>` only for a measured bottleneck, with ABI documentation, independent build/test and byte-for-byte or tolerance-defined parity. Record any architecture decision and its trade-off before committing cross-package or wire-format changes.

Use only authorized test Macs and disposable data. Start with fake transport and local deterministic tests; add physical two-Mac acceptance for the real runtime. Do not bypass macOS permissions or claim features are verified if they are only simulated. No credentials, captured private material, derived build products or test recordings with personal content in commits.

Push small focused branches/PRs only after running the relevant local tests. Each PR lists the exact head, tested scenarios, commands, results, omissions, and the next step. Do not publish a release or bypass repository protections. If a test needs a second Mac that is not available, mark only that scenario blocked and continue with independent tests and work. The overall deliverable is a reproducible, secure, usable Mac-to-Mac session on a LAN, not just two app shells.
