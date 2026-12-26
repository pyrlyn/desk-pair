---
title: Agent permissions onboarding
tags:
  - desk-pair
  - spec
---

# Agent permissions onboarding

macOS grants no app Accessibility or Screen Recording at install. Only the person at the Mac can turn them on, in System Settings, with an administrator password. The Agent therefore walks that person through it, one permission per step.

## Permissions

| Step | Permission | Why the Agent needs it | How the Agent knows it is on |
| --- | --- | --- | --- |
| 1 | Accessibility | Posting mouse and keyboard events (CGEvent) for a Client that has control | `AXIsProcessTrustedWithOptions`, which changes while the app runs |
| 2 | Screen Recording | Capturing the shared display (ScreenCaptureKit) for a Client that may see it | `CGPreflightScreenCaptureAccess`, which may keep its old answer until the app restarts |
| 3 | Local Network | Publishing over Bonjour and accepting connections from Macs nearby | It cannot: macOS has no public call that reports this permission, so the person confirms the step |

No other privacy permission is used. Files are received into `~/Downloads/DeskPair` and sent from paths the person picks or drops, which needs no grant.

## When the flow shows

- At launch, when any step is not done. A step is done when its permission is on; the Local Network step is done once the person has confirmed it on this Mac. The confirmation is kept in `~/Library/Application Support/DeskPair Agent/`.
- While the Agent runs, it checks the permissions every second. When a permission that was on turns off, the flow shows again at that step, even if the person chose "Not now" before.
- "Not now" hides the flow until a permission turns off or the Agent starts again. The status lines in the main window keep a "Set up" button that brings the flow back.
- When the last step is done, the flow closes.

The flow is a card at the top of the window. The rest of the window stays usable, so a session can still be approved or ended while a permission is missing.

## Steps

Each step shows "Step N of 3", a title, why the permission is needed, what to do, and "Open System Settings", which opens the exact pane:

| Permission | Pane |
| --- | --- |
| Accessibility | `x-apple.systempreferences:com.apple.preference.security?Privacy_Accessibility` |
| Screen Recording | `x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture` |
| Local Network | `x-apple.systempreferences:com.apple.preference.security?Privacy_LocalNetwork` |

Apple does not document these URLs. They were checked on macOS 27 in the Lume VM; on macOS 27 the Accessibility URL opens "System & App Protection Override".

Before opening the Accessibility or Screen Recording pane for the first time, the Agent calls the matching request (`AXIsProcessTrustedWithOptions` with the prompt option, `CGRequestScreenCaptureAccess`), which is how macOS learns that the app asks. On macOS 27 this does not put DeskPair Agent in the System & App Protection Override list: that list stays empty until the person adds the app with "+". For that, each of the two steps has "Show DeskPair Agent in Finder", and the step text says to use "+".

The detected steps move on by themselves as soon as the permission is seen. The Local Network step ends with "Done".

## Relaunch

macOS applies Screen Recording to a running app only after it restarts. Once the person has opened the Screen Recording pane and the permission still reads as off, the step adds: "Turned it on? macOS applies it after DeskPair Agent restarts." and a "Relaunch DeskPair Agent" button. During a session it also says that relaunching ends the session.

Relaunching starts a new instance of the same app bundle and quits this one once the new one has launched. Sharing starts off in the new instance, as on every launch.

## UI text

| Step | Title | Why | What to do |
| --- | --- | --- | --- |
| Accessibility | Allow remote mouse and keyboard | DeskPair Agent moves the pointer and types only for a Mac you let control this one, and only while "Let them control the mouse and keyboard" is ticked. | In System Settings, turn on DeskPair Agent. If it is not listed, click + and choose it. On macOS 27 this list is called System & App Protection Override. |
| Screen Recording | Allow showing this screen | DeskPair Agent sends a picture of this screen only to a Mac you let see it, and only while "Let them see this screen" is ticked. | Under Screen & System Audio Recording, turn on DeskPair Agent. If it is not listed, click + and choose it. |
| Local Network | Allow the local network | Macs nearby find DeskPair Agent and connect to it over the local network. macOS asks the first time you turn sharing on; choose Allow. | macOS does not tell apps whether this is allowed. If DeskPair Client cannot find this Mac, turn on DeskPair Agent here. |

## Not covered

- An app signed with a Developer ID keeps its grants across updates; the ad-hoc signed development build does not, so every rebuild runs the flow again.
- A Local Network permission turned off later is not detected.
