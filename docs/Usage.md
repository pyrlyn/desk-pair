---
title: Usage
tags:
  - desk-pair
  - guide
---

# Usage

DeskPair has no installer and no released build. You build both apps from this repository and run
them on two Macs on the same local network, or with the Agent in a macOS guest on one Mac as in
[[lume-acceptance]].

## Build and open the apps

```bash
./gradlew :apps:client-macos:assembleApp :apps:agent-macos:assembleApp
open "apps/agent-macos/build/app/DeskPair Agent.app"     # on the Mac to be controlled
open "apps/client-macos/build/app/DeskPair Client.app"   # on the operator's Mac
```

Requirements and other build commands are in [[Build]].

## On the Mac being controlled: DeskPair Agent

1. Open DeskPair Agent. The window shows this Mac's name and its identity code.
2. Follow the permissions guide at the top of the window. It takes one permission at a time, and
   **Open System Settings** opens the exact pane:
   - **Accessibility**, needed for remote mouse and keyboard. On macOS 27 it is granted through
     "System & App Protection Override", where you add the app with "+".
   - **Screen Recording**, needed to show the screen. macOS applies it after a restart, so the
     guide offers **Relaunch DeskPair Agent**.
   - **Local Network**, needed so that Macs nearby can find this one. macOS cannot report it, so
     you confirm the step with **Done**.

   **Not now** hides the guide; **Set up** next to a missing permission brings it back. The full
   behavior is in [[agent-permissions]].
3. Turn the switch on. The label changes to "Allowing connections from Macs on this local
   network". macOS asks for **Local Network** access the first time. The Agent now listens on TCP
   port 9847 and publishes itself over Bonjour under the Mac's name.
4. When a Client connects, the window shows its name and identity code. Compare the code with the
   one on the Client, then choose **Allow** or **Decline**. A request nobody answers expires after
   60 seconds.
5. Allowing only opens the session. Tick what to share:
   - Let them see this screen
   - Let them control the mouse and keyboard
   - Let them send files to this Mac
   - Allow sending files to them

   A capability the Client asked for is marked "requested". Unticking one revokes it at once.
6. **End session** closes the session whatever the Client does. Turning the switch off, or
   quitting the app, closes the port, removes the Bonjour service and ends any session.

> [!note]
> The Agent bundle is ad-hoc signed, so every rebuild is a new app to macOS privacy settings and
> the old grants no longer apply. Reset them and grant again:
> `tccutil reset ScreenCapture dev.pyrlyn.deskpair.agent`, then the same for `Accessibility`,
> `ListenEvent` and `PostEvent`. Details are in [[0001-lume-vm-acceptance]].

## On a Windows or Linux computer: DeskPair Agent

Build and start it as [[Build#Agent for Windows and Linux]] says. The window works as on a Mac, with
two differences:

- There are no permission rows. On Wayland the desktop asks which screen to share each time a
  Client starts viewing; declining it leaves the Client without a picture. Windows Firewall asks once
  whether to let the Agent receive connections.
- Remote Command is the Windows or Super key, and remote Option is Alt. Copy is Control-C there, as
  on that computer's own keyboard.

## On the operator's Mac: DeskPair Client

1. Open DeskPair Client and answer the Local Network prompt. Agents that are sharing appear in the
   host list as "Found on the local network".
2. Choose **Connect** on a host. If the Mac is not listed, type its address in the field above the
   list, as `host` or `host:port`; without a port the Client uses 9847.
3. The Client shows the host's name and identity code while it waits for approval. On a first
   connection, check that the Agent shows the same code before its user allows the request. A
   later connection says "Paired before".
4. Once the session is open, nothing is granted yet. Use **Request view**, **Request control**,
   **Allow sending files** and **Allow receiving files** to ask; the person at the Agent decides.
5. With view granted, the first display of the host appears. With control granted, move the
   pointer onto the picture to use the remote Mac and off its edge to come back. Keys go to the
   remote Mac only while the pointer is over the picture; leaving the picture or switching to
   another app releases everything held on the host.
6. **Disconnect** ends the session.

The host list also contains entries marked "Simulated". They run a scripted host inside the Client
with no network, and exist to exercise the screens: approval, view only, control and its
revocation, a declined request, an incompatible protocol version, a changed identity, a dropped
link and a session ended by the host.

## Sending files

Both apps have the same transfers panel.

- To send, choose **Send files…** in the panel or drop files on the app window. Sending is possible only
  while the matching capability is granted: `files-to-host` for the Client, `files-to-client` for
  the Agent.
- Each incoming file waits for its own **Accept** or **Decline** on the receiving Mac.
- Accepted files land in `~/Downloads/DeskPair`. A file is never overwritten: an existing name is
  refused as a name conflict.
- The receiver checks the size and the SHA-256 hash before the file appears under its name. A
  cancelled, failed or interrupted transfer leaves no partial file there.
- Either side can cancel a transfer that has not finished.
- A file can be up to 16 GiB. Names that start with a dot or contain `/` or `:` are refused.

## When a session ends

The Client explains why: the user or the host ended it, the host declined, nobody answered in
time, the host is busy with another Mac, access was revoked, the connection was lost, the versions
are incompatible, or the host's identity changed.

> [!warning]
> "This host's identity changed" means the host presented a different key than the one paired
> under that name or address. The Client refuses the connection. Choose **Forget old pairing**
> only when you know why the key changed, for example because the Agent was reinstalled; the next
> connection is then a first pairing that the host must approve again.

## Data on disk

| What | Where |
| --- | --- |
| Client identity key | `~/Library/Application Support/DeskPair Client/identity/identity.txt` |
| Client pairings | `~/Library/Application Support/DeskPair Client/trust.tsv` |
| Agent identity key | `~/Library/Application Support/DeskPair Agent/identity/identity.txt` |
| Agent permission steps you confirmed | `~/Library/Application Support/DeskPair Agent/permissions-confirmed` |
| Received files | `~/Downloads/DeskPair` |

The identity files hold the private key in plain text. Keychain storage is on the
[roadmap](../roadmap.md).

## Limitations

- One display per session, and one Client per Agent at a time.
- The transport cipher is not the production design; see [[Architecture#Transport security]].
- Not verified on two physical Macs; see [[Overview#What is still open]].

## Using the packages from code

The shared packages are consumed inside this build, not published. Their public APIs are described
in [[Modules]]. The transport's two entry points, from its
[README](../packages/transport-macos/README.md) and tests:

```kotlin
// Agent side
val identity = TransportIdentity.loadOrCreate(storageDirectory, deviceName)
val host = HostEndpoint(identity)
host.setAdvertising(true)
val link = host.acceptHandshake()          // SecuredLink: authenticated peer + Connection

// Client side
val client = ClientEndpoint(identity)
val link = client.connectManual(ManualTarget("127.0.0.1", DEFAULT_LISTEN_PORT))
```
