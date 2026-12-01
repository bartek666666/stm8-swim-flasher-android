# STM8 SWIM Flasher for Android

[![Release](https://img.shields.io/github/v/release/bartek666666/stm8-swim-flasher-android)](https://github.com/bartek666666/stm8-swim-flasher-android/releases)
[![License: GPL-2.0-or-later](https://img.shields.io/badge/license-GPL--2.0--or--later-blue)](LICENSE)
![Android](https://img.shields.io/badge/Android-USB%20OTG%2C%20no%20root-3DDC84)

Flash an STM8 microcontroller from an Android phone with an **ST-Link V2** (or V2-1) connected through a **USB OTG**
adapter — no PC, no root. Written for the HY368 / ZTRV-368 radiator valve firmware
([hy368-trv-stm8-fw](https://github.com/bartek666666/hy368-trv-stm8-fw)), target **STM8L052C6**.

The ST-Link / SWIM protocol code is a Kotlin port of `stlinkv2.c` from
[stm8flash](https://github.com/vdudouyt/stm8flash) (Valentin Dudouyt and contributors), running on the Android USB
Host API instead of libusb.

<p align="center"><img src="docs/screenshot-en.png" alt="STM8 SWIM Flasher main screen" width="400"></p>

## Features
- **Info** — ST-Link version, SWIM connection test, read-out protection state and option bytes.
- **Backup** — option bytes, EEPROM and the whole 32 KB flash to
  `Android/data/pl.bartek.stm8flash/files/backups/<date-time>/{opt,eeprom,flash}.bin` (`adb pull` friendly).
- **Write** — Intel HEX (`.ihx`) to flash: only changed 128-byte blocks are programmed (fast mode for empty blocks),
  then everything is read back and verified, then the MCU is reset. The chosen file is remembered and re-read on every
  write, so a file updated by Syncthing / a file manager is picked up automatically.
- **Reset** — restart the MCU.
- **Wake / LCD off** (optional) — publishes `{"display_always_on":"ON"|"OFF"}` to `zigbee2mqtt/<device>/set` over MQTT,
  so the valve's MCU stays awake for SWIM (a sleeping MCU answers `SWIM error 0x04`). Broker, user, password, base topic
  and device name are set under **MQTT…** (stored only on the phone).
- **English / Polish UI** — follows the system language; override it with **🌐** in the app (or, on Android 13+, in
  *Settings → Apps → STM8 Flasher → Language*).

Deliberately **not** supported: writing option bytes or EEPROM, removing read-out protection. Use `stm8flash` on a PC
for that.

## Wiring
Phone → USB-C OTG adapter → ST-Link V2 → valve pads (V3.2 / V4.0 board): **3.3 V → V**, **SWIM → S**, **GND → G**,
**RST → R**. **Take the batteries out** — the valve runs from the ST-Link 3.3 V (powered by the phone's OTG port); enough
for reading and flashing, too weak for the motor. See [docs/hardware.md](https://github.com/bartek666666/hy368-trv-stm8-fw/blob/main/docs/hardware.md).

<p align="center">
  <img src="https://raw.githubusercontent.com/bartek666666/hy368-trv-stm8-fw/main/docs/flashing-wired.jpg" alt="Valve with batteries out, ST-Link wired to the V S G R pads" width="380">
  <img src="https://raw.githubusercontent.com/bartek666666/hy368-trv-stm8-fw/main/docs/flashing-phone.jpg" alt="The app after a verified write" width="190">
</p>

First connection: Android asks for USB permission (tick "always open" to start the app automatically when the
ST-Link is plugged in).

## Recommended first run
1. **Info** — must report `SWIM OK`. On `SWIM error 0x04` touch a valve key (or **Wake**) and retry.
2. **Backup** — compare `flash.bin` with a PC backup (`stm8flash -c stlinkv2 -p stm8l052c6 -s flash -r pc.bin`).
3. **Write** the firmware already in the valve — `0 block(s) programmed`, verify OK.
4. Then write the new firmware.

## Download
APK: **[Releases](https://github.com/bartek666666/stm8-swim-flasher-android/releases)** (debug-signed; allow installing from unknown sources).

## Build
Android SDK (compileSdk 37, build-tools 37.0.0), JDK 21, no third-party libraries:
```sh
./gradlew test assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
Set `sdk.dir` in `local.properties`; run Gradle with JDK 21 (`JAVA_HOME=/path/to/jdk-21 ./gradlew …`).
Logs: `adb logcat -s Stm8Flash`.

## Adding another STM8
Add an entry to `Stm8Device.ALL` (`Stm8Device.kt`) with the values from stm8flash's `stm8.c` (flash/EEPROM/option
ranges, block size, `REGS_STM8S` / `REGS_STM8L`). STM8S parts also need the `FLASH_NCR2` write (not ported yet).

## License
GPL-2.0-or-later (derived from stm8flash) — see [LICENSE](LICENSE). The rest of the firmware repository is MIT.
