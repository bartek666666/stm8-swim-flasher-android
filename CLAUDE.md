# STM8 SWIM Flasher (Android) — mapa kodu (vault 2.072)

## Stack / środowisko
- Kotlin, bez bibliotek (JUnit tylko w testach); `pl.bartek.stm8flash` 0.2, minSdk 28 (Note 8 = Android 9, Note 10+ = Android 12)
- Jak `tof-scanner`: JDK 21 (`JAVA_HOME=/usr/lib/jvm/java-21-openjdk`, system default to 27), SDK `/opt/android-sdk`, compileSdk 37, build-tools 37.0.0, AGP 9.4.1 (wbudowany Kotlin)
- `./gradlew test assembleDebug` → `adb -s <telefon> install -r app/build/outputs/apk/debug/app-debug.apk`; logi `adb logcat -s Stm8Flash`
- Licencja **GPL-2.0-or-later** (port stm8flash) — reszta repo FW na MIT. Lustro: repo `bartek666666/stm8-swim-flasher-android`
  (`git subtree push --prefix=android flasher main` z katalogu `fw/`)

## Pliki (`app/src/main/java/pl/bartek/stm8flash/`)
- `StLink.kt` — port `stlinkv2.c` (źródło: `/usr/src/debug/stm8flash-git/stm8flash/stlinkv2.c`): `open` (wejście w SWIM, CSR 0xA1, high speed),
  `readRange`, `writeFlash` (unlock PUKR, tylko zmienione bloki, fast mode dla pustych, EOP w IAPSR), `readByte`, `reset`, `close`;
  `swimWithData` = komenda + odpytywanie READSTATUS (4 identyczne statusy = błąd, 0x04 = MCU śpi)
- `Stm8Device.kt` — tabela układów (na razie STM8L052C6, wartości z `stm8.c`)
- `IntelHex.kt` — parser .ihx (00/01/02/04, sumy kontrolne, dane spoza flash = błąd) → `HexImage`
- `Flasher.kt` — operacje: `info`, `backup` (opt/eeprom/flash → `files/backups/<ts>/`), `write` (zapis + weryfikacja), `reset`;
  każda kończy się resetem MCU
- `Mqtt.kt` — minimalny MQTT 3.1.1 (CONNECT/PUBLISH QoS0/DISCONNECT) do `display_always_on`
- `MainActivity.kt` — jeden ekran bez XML-layoutów, zgoda USB (`PendingIntent` FLAG_MUTABLE), SAF z trwałym URI pliku, ustawienia MQTT w SharedPreferences
- `res/values{,-pl}/strings.xml` — EN + PL; język wybierany przyciskiem 🌐 (`lang` w prefs `settings`: ""/en/pl, `attachBaseContext` + `recreate()`), `res/xml/locales_config.xml` = język aplikacji w Ustawieniach (Android 13+); `res/xml/device_filter.xml` — 0483:3748 / 0483:374B
- `app/src/test/…/IntelHexTest.kt` — m.in. parsowanie prawdziwego `../build/trvfw.ihx` (ścieżka z `app/build.gradle.kts`)

## Stan
- 2026-11-30: wersja 0.1 zbudowana, testy jednostkowe OK; **nie testowana na sprzęcie** (kolejność testu: Info → Kopia vs kopia z PC → wgranie tego samego FW → nowy FW)
