# DeskPair Agent (`apps/agent-macos`)

The app on the Mac being controlled. It publishes itself on the local network, asks its user to approve each Client, and shares only what that user ticks: the screen, control of the mouse and keyboard, files in each direction.

## How it works

- **Listening.** Turning sharing on opens TCP port 9847 (`DEFAULT_LISTEN_PORT` in `packages/transport-macos`) and publishes `_deskpair._tcp` over Bonjour under the Mac's name. Turning it off closes the port, removes the service and ends any session. The Agent has no server, account, relay or unattended mode.
- **Pairing.** A connecting Client shows its identity code. The user compares it with the code shown on the Client, then chooses Allow or Decline. Allowing opens the session only: nothing is shared until a capability is ticked, and unticking one revokes it at once.
- **Screen.** `DPScreenStreamer` (`src/nativeInterop/objc/DPAgentMedia.m`) captures one display with ScreenCaptureKit at up to 30 frames per second, scaled to at most 1920 pixels on the long side. VideoToolbox encodes it as H.264 at about 8 Mbit/s, with a keyframe at least every 240 frames and whenever a receiver joins. The stream counts as live only once its first keyframe is sent.
- **Input.** `DPInput` posts mouse and keyboard events with CGEvent, using the display's points. Keys travel as macOS virtual key codes, so a physical key means the same key under any layout. Input is accepted only while control is granted. Everything held is released when control is revoked, the session ends or the link drops.
- **Files.** `packages/files` runs transfers in both directions. Each incoming file needs its own Accept, and the transfer is checked with a SHA-256 hash. Accepted files land in `~/Downloads/DeskPair`. A name conflict, low disk space, a bad hash, a cancel or a lost link ends the transfer as failed with the reason, and a partial file is never published.
- **Logic and platform.** `AgentController` holds the session logic and is tested with a fake platform. `Main.kt` connects it to the transport, capture, input and the Compose UI in `AgentApp.kt`.

## Permissions

The Agent asks macOS in the normal way and never works around TCC. A guide walks the user through each permission, one step at a time, at launch and whenever one is missing or turned off; `docs/agent-permissions.md` is its spec.

- **Accessibility** is needed for remote mouse and keyboard. On macOS 27 it appears as "System & App Protection Override", where the app is added with "+".
- **Screen Recording** is needed to show the screen. macOS applies it after a restart, so the guide offers "Relaunch DeskPair Agent".
- **Local Network** is asked by macOS the first time sharing is turned on. macOS cannot report it, so the user confirms that step.

The build is ad-hoc signed, so each rebuild is a new app to TCC. Reset the old entries with `tccutil reset ScreenCapture dev.pyrlyn.deskpair.agent`, then the same for `Accessibility`, `ListenEvent` and `PostEvent`, and grant again (see `docs/adr/0001-lume-vm-acceptance.md`).

## Natigen macOS

The permission calls (`src/macosArm64Main/.../MacPermissions.kt`) go through [Natigen macOS](https://github.com/natigen/natigen-macos-kotlin), a Maven dependency: `dev.pyrlyn.macos:appkit`, `:corefoundation` and `:coregraphics`, version `0.1.0-sdk27.2` (`gradle/libs.versions.toml`). These are the coordinates its own build declares; it is not on a public registry yet. Until it is, publish a local build once per machine:

```bash
git clone https://github.com/natigen/natigen-macos-kotlin.git
cd natigen-macos-kotlin
cat > /tmp/natigen-publish-local.init.gradle.kts <<'KTS'
allprojects { if (name in setOf("corefoundation", "coregraphics", "appkit", "foundation")) apply(plugin = "maven-publish") }
KTS
gradle -I /tmp/natigen-publish-local.init.gradle.kts :corefoundation:publishToMavenLocal :coregraphics:publishToMavenLocal :appkit:publishToMavenLocal :foundation:publishToMavenLocal
```

`settings.gradle.kts` lets only the `dev.pyrlyn.macos` group come from `mavenLocal`, and `gradle/verification-metadata.xml` pins the checksums of the build made for this change. A local build of another commit has other checksums: regenerate them with `./gradlew --write-verification-metadata sha256 :apps:agent-macos:assembleApp`. Once Natigen macOS is published, drop the `mavenLocal` block and record the registry's checksums.

What the guide needs that Natigen macOS does not offer yet, so `MacPermissions.kt` calls the Kotlin/Native `platform.*` declarations those modules build on:

| Needed | Natigen macOS today |
| --- | --- |
| `AXIsProcessTrusted`, `AXIsProcessTrustedWithOptions`, `kAXTrustedCheckOptionPrompt` | No ApplicationServices or HIServices module |
| `CGPreflightScreenCaptureAccess`, `CGRequestScreenCaptureAccess` | `coregraphics` has only an example function |
| `NSWorkspace` open URL, `activateFileViewerSelectingURLs`, `openApplicationAtURL` with `createsNewApplicationInstance` | `appkit` has only an example function |
| A mutable `CFDictionary` for the prompt option | `corefoundation` has only an example function |
| A published Maven artifact | Not published; `maven-publish` is not applied in its build |
| Local Network status | Nothing to bind: macOS has no public API for it |

## Enable, disable, test

```bash
./gradlew :apps:agent-macos:assembleApp
open "apps/agent-macos/build/app/DeskPair Agent.app"
```

- **Enable:** turn on "Allowing connections from Macs on this local network".
- **Disable:** turn the switch off, or quit the app. Either one closes the port and removes the Bonjour service.
- **Unit tests:** `./gradlew :apps:agent-macos:macosArm64Test`.
- **Live test:** `docs/lume-acceptance.md`.

## Limitations

- One display per session: the Client shows the first display the Agent reports.
- The transport cipher and its key storage belong to T3 and are not yet the production design (see `roadmap.md`).
- The build is unsigned apart from the ad-hoc signature, and it is not notarized.
