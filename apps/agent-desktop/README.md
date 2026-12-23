# DeskPair Agent for Windows and Linux

The Agent for computers that are not Macs. It shares the controller and the window with
[`apps/agent-macos`](../agent-macos/README.md) and speaks the same protocol, so the DeskPair Client
needs nothing new. Design, limits and what was verified: [Agent-desktop](../../docs/Agent-desktop.md).

## Requirements

| System | Needs |
| --- | --- |
| Windows 10 or 11, x64 | Nothing else. |
| Linux with X11, x64 or arm64 | A window manager, 24-bit color and the system libraries below. |
| Linux with Wayland, x64 or arm64 | A desktop portal with ScreenCast and RemoteDesktop (GNOME, KDE Plasma), PipeWire, and the system libraries below. |

A desktop installation usually has the libraries already. On a minimal Debian or Ubuntu:

```bash
sudo apt install libgl1 libegl1 libxtst6 libxrandr2 libxcb-shm0 libpulse0 libasound2t64 libva2 libva-drm2
```

Wayland also needs `gstreamer1.0-pipewire` and `gstreamer1.0-plugins-base`. `no jniavutil in
java.library.path` in the Agent's output means that one of the first list is missing.

TCP port 9847 and UDP port 5353 (mDNS) must be open to the local network.

## Build, test, run

```bash
./gradlew :apps:agent-desktop:check
./gradlew :apps:agent-desktop:portable -PdeskpairTarget=linux-x64
java -cp 'apps/agent-desktop/build/portable/linux-x64/*' dev.pyrlyn.deskpair.agent.desktop.MainKt
```

Targets, installers and lock files are described in [Build](../../docs/Build.md).

## Licenses

FFmpeg is used in its LGPL v3 build, with Cisco's OpenH264 (BSD) as the encoder. Do not switch to the
`-gpl` artifacts: they would put the whole Agent under the GPL.
