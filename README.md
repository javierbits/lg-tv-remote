# LG Remote

Android remote control for LG webOS TVs. Kotlin + Jetpack Compose, protocol implemented
directly (no third-party TV library). Controls the TV over your local network.

## Features

- **D-pad** — up/down/left/right, OK, BACK, HOME
- **Numbers** — 0–9, channel up/down
- **Touchpad** — drag moves the pointer, tap clicks, two-finger drag scrolls
- **Power** — turns the TV off; when the TV is asleep it wakes it with `system/turnOn`
  and falls back to wake-on-LAN (MAC is read from the TV once paired)
- **Link** — SSDP discovery (`urn:lge-com:service:webos-second-screen:1`), manual IP
  entry, pairing prompt accepted on the TV, client key stored on the phone,
  automatic reconnect on launch, forget TV

## Requirements

- LG TV running webOS (2016 or newer is a safe bet), on the same network as the phone
- Phone with Android 8.0 (API 24) or newer
- For power-on while off: the TV setting *General → Mobile TV On* (network standby)
  must be enabled; without it the TV only answers after it wakes

## Pairing

1. Open the app and tap **LINK**.
2. Pick the TV found on the network, or type its IP address
   (*Settings → Network → Wired/Wireless connection → IP* on the TV).
3. The TV shows a prompt. Accept it with the TV's own remote.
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
pairing handshake, client-key persistence, model/MAC discovery, the raw pointer-socket
frames (`button`, `click`, `move`, `scroll`) and the `system/turnOff` request.

## Protocol

- Transport: `ws://<tv>:3000` (webOS "second screen"). Pairing registers a signed
  manifest (`app/src/main/assets/lg_manifest.json`, the same one LG's test app uses)
  with `pairingType: PROMPT`; the TV answers `registered` with a client key.
- Commands are `ssap://…` requests. Buttons, pointer moves and scroll use the
  raw-text socket from `ssap://com.webos.service.networkinput/getPointerInputSocket`
  (`type:button\nname:ENTER\n\n`, `type:move\ndx:…\ndy:…\n\n`, `type:click\n\n`,
  `type:scroll\ndx:0\ndy:…\n\n`).
- Discovery is SSDP multicast on `239.255.255.250:1900` with the LG second-screen
  service type. TV replies are filtered for `webOS`/`LGE`.

Reference implementations: [aiopylgtv](https://github.com/chros73/aiopylgtv).

## Layout

- `LgTvRemote.kt` — connection, pairing, requests, pointer socket, power, SSDP
- `TvStore.kt` / `TvLinkStore.kt` — persisted link (IP, client key, MAC, model)
- `ui/` — Compose screens: header/power, mode tabs, D-pad, numpad, touchpad, link panel

## Limitations

- One TV at a time.
- Buttons only: no text-keyboard input, voice, or media transport keys.
- Plain `ws://` on the LAN (that is what webOS exposes); cleartext traffic is enabled
  for the app.
