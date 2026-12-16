# `apps/shared-macos`

Desktop pieces that both macOS apps need. It lives under `apps/` rather than `packages/` because it uses AppKit and Compose.

- `TransfersPanel`: the Compose list of transfers in both directions, with Accept, Decline, Cancel and progress.
- `pickFiles` (an `NSOpenPanel`) and `acceptFileDrops` (dropping files on a window, through `DPDesktop.m`).
- `receiveDirectory()`: received files go to `~/Downloads/DeskPair`.
- `diskTransfers` and `offerPaths`: `packages/files` connected to the real disk.
