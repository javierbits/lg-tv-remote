# LG Remote

<p>
  <a href="https://x.com/javierbits">
    <img alt="Follow @javierbits on X" src="https://img.shields.io/badge/Follow_%40javierbits-000000?style=for-the-badge&logo=x&logoColor=white">
  </a>
  <a href="https://ko-fi.com/javierbits">
    <img alt="Support me on Ko-fi" src="https://img.shields.io/badge/Ko--fi-Support_me-FF5E5B?style=for-the-badge&logo=ko-fi&logoColor=white">
  </a>
  <a href="https://github.com/javierbits/lg-tv-remote/releases/latest">
    <img alt="Latest release" src="https://img.shields.io/github/v/release/javierbits/lg-tv-remote?style=for-the-badge">
  </a>
</p>

Android remote control for LG webOS TVs. Kotlin + Jetpack Compose, protocol implemented
directly (no third-party TV library). Controls the TV over your local network.
Package: `com.javierbits.lgtvremote`.

## Demo

![LG Remote demo](assets/demo.gif)

[Watch the demo as MP4](assets/demo.mp4)

## Features

- **D-pad** — up/down/left/right, OK, BACK, HOME, volume up/down
- **Input** — numpad (0–9, channel up/down) or the phone keyboard for typing into TV fields
- **Touchpad** — drag moves the pointer, tap clicks, two-finger drag scrolls
- **Power** — turns the TV off; when the TV is asleep it wakes it with `system/turnOn`
  and falls back to wake-on-LAN (MAC is read from the TV once paired)
- **Link** — SSDP discovery (`urn:lge-com:service:webos-second-screen:1`), manual IP
  entry, pairing with the PIN the TV displays (typed on the phone, no TV remote
  needed), client key stored on the phone, automatic reconnect, forget TV

## Install

Download the signed APK from [Releases](https://github.com/javierbits/lg-tv-remote/releases)
and install it with `adb install -r lg-remote-*.apk` (or sideload it on the phone).

## Requirements

- LG TV running webOS (2016 or newer is a safe bet), on the same network as the phone
- Phone with Android 8.0 (API 24) or newer
- For power-on while off: the TV setting *General → Mobile TV On* (network standby)
  must be enabled; without it the TV only answers after it wakes

## Pairing

1. Open the app and tap **LINK**.
2. Pick the TV found on the network, or type its IP address
   (*Settings → Network → Wired/Wireless connection → IP* on the TV).
3. The TV displays a PIN. Type it into the app.
4. The phone stores the client key and reconnects automatically from then on.

The TV lists the app as **LG Remote App** (the signed manifest LG accepts).

## Build

JDK 17 and Android SDK 35 are required:

```sh
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug        # -> app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release builds are signed with the local debug key so they install as-is. Swap
`signingConfig` in `app/build.gradle.kts` for a real keystore before publishing.

### arm64 Linux hosts

The Android Gradle Plugin downloads an x86_64 `aapt2`, which cannot run on an arm64
host without qemu. Point it at an aarch64 build instead:

```sh
echo "android.aapt2FromMavenOverride=/path/to/aarch64/aapt2" >> ~/.gradle/gradle.properties
```

Static aarch64 builds are published in `lzhiyong/android-sdk-tools` releases
(`build-tools/aapt2` in `android-sdk-tools-static-aarch64.zip`).

## Tests

```sh
./gradlew testDebugUnitTest
```

`LgTvRemoteTest` runs the client against a mock TV (MockWebServer) and asserts the
blacklisted-manifest retry with the unsigned manifest, the PIN flow
(`ssap://pairing/setPin`), client-key persistence, model/MAC discovery, the raw
pointer-socket frames (`button`, `click`, `move`, `scroll`) and `system/turnOff`.

## Protocol

The implementation follows current firmware and LG's own reference clients
(ConnectSDK, aiowebostv):

- Transport: `wss://<tv>:3001` first (self-signed certificate accepted), falling back
  to `ws://<tv>:3000` on older webOS. The working scheme is remembered.
- Pairing uses `pairingType: "PIN"`. The register manifest
  (`app/src/main/assets/lg_manifest.json`) is sent signed first; newer firmware
  rejects the legacy certificate with `403 Pairing rejected: blacklisted certificate
  detected`, so the app retries with the unsigned manifest (permissions merged).
- The TV shows a PIN. The app sends `ssap://pairing/setPin` `{"pin": "<pin>"}`, and the
  TV answers `registered` with a client key that is stored on the phone.
  `pairingType: "PROMPT"` is still handled for older firmware that asks for
  confirmation on the TV.
- Commands are `ssap://…` requests. Buttons, pointer moves and scroll use the
  raw-text socket from `ssap://com.webos.service.networkinput/getPointerInputSocket`
  (`type:button\nname:ENTER\n\n`, `type:move\ndx:…\ndy:…\n\n`, `type:click\n\n`,
  `type:scroll\ndx:0\ndy:…\n\n`).
- Power-on wakes the panel with a wake-on-LAN magic packet (`system/turnOn` is a no-op
  on current firmware); power-off uses `system/turnOff`.
- Discovery is SSDP multicast on `239.255.255.250:1900` with the LG second-screen
  service type. TV replies are filtered for `webOS`/`LGE`.

References: [aiowebostv](https://github.com/home-assistant-libs/aiowebostv),
[Connect SDK](https://github.com/ConnectSDK/Connect-SDK-Android-Core).

## Layout

- `LgTvRemote.kt` — connection, pairing, requests, pointer socket, power, SSDP
- `TvStore.kt` / `TvLinkStore.kt` — persisted link (IP, client key, MAC, model)
- `ui/` — Compose screens: header/power, mode tabs, D-pad, numpad, touchpad, link panel

## Limitations

- One TV at a time.
- Buttons only: no text-keyboard input, voice, or media transport keys.
- Plain `ws://` on the LAN (that is what webOS exposes); cleartext traffic is enabled
  for the app.
