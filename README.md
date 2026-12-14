<div align="center">

<img src="docs/images/logo.svg" width="104" alt="Isı Pompası logo">

# Isı Pompası

**A native Android app that controls and monitors a Tuya-based air-to-water heat pump —<br>
every sensor the unit reports, live efficiency, energy history and its own automation.**

![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)
![Java](https://img.shields.io/badge/Java-8%20source-E76F00?logo=openjdk&logoColor=white)
![Tuya 3.4](https://img.shields.io/badge/Tuya-LAN%20protocol%203.4-FF4800)
![Core dependencies](https://img.shields.io/badge/core%20dependencies-0-2EAD5B)
![Lite APK](https://img.shields.io/badge/lite%20APK-~200%20kB-2B8BE6)

<br>

<img src="docs/images/home-animation.gif" width="460" alt="Home screen: the fan spins and the pipes flow while the heat pump is running">

<sub>The home screen draws the installation live: the fan turns and the pipes flow only while the unit is actually running.</sub>

</div>

---

## Why

A heat pump is the largest electrical load in the house, and it is a machine that rewards attention:
a few degrees on the water set-point, a blocked filter or a badly timed defrost show up directly on the bill.

The companion apps that ship with these units do not help with any of that. They cover the basics —
power, mode, set-point — and stop there. The data the controller already has — water temperatures on
both sides, flow rate, compressor speed, expansion valve position, voltage and current — stays out of
sight, there is no efficiency figure or energy history, and there is no room to customise what the
app shows or does.

This project takes the opposite approach:

- **Show everything.** All data points the unit publishes, with plain-language notes on what a healthy value looks like.
- **Compute what the unit does not report.** Electrical power, heat output and COP are derived from raw sensors, live and per billing period.
- **Keep a record.** Readings are logged in the background, so yesterday, last month and last winter can be compared.
- **Automate on your own terms.** Weather compensation and a room-temperature trim, both adjustable from the phone.
- **Stay local.** On the home network the phone talks straight to the heat pump; the cloud is only the path home when you are away.

## Screens

<table>
  <tr>
    <td align="center" width="33%"><img src="docs/images/home.png" width="250" alt="Home"><br><b>Home</b><br><sub>Indoor and outdoor temperature, state, one-tap power</sub></td>
    <td align="center" width="33%"><img src="docs/images/automation.png" width="250" alt="Automation"><br><b>Automation</b><br><sub>Weather-compensation curve, editable point by point</sub></td>
    <td align="center" width="33%"><img src="docs/images/performance-values.png" width="250" alt="Operating values"><br><b>Operating values</b><br><sub>Compressor, valves, fans, pump, protections</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/images/performance-power-cop.png" width="250" alt="Power and COP"><br><b>Power &amp; COP</b><br><sub>Live draw and efficiency, with an explanation of the number</sub></td>
    <td align="center"><img src="docs/images/period-energy.png" width="250" alt="Energy by period"><br><b>Energy by period</b><br><sub>Today, week, month, year — in kWh or in money</sub></td>
    <td align="center"><img src="docs/images/temperature-24h.png" width="250" alt="24-hour temperature chart"><br><b>24-hour chart</b><br><sub>Indoor vs outdoor; drag a finger to read any moment</sub></td>
  </tr>
  <tr>
    <td align="center"><img src="docs/images/fault-codes.png" width="250" alt="Fault codes"><br><b>Fault codes</b><br><sub>Every E/P code with its meaning and first checks</sub></td>
    <td align="center"><img src="docs/images/settings-modes.png" width="250" alt="Modes"><br><b>Set-point &amp; modes</b><br><sub>All seven operating modes, silent mode, limits</sub></td>
    <td align="center"><img src="docs/images/settings-device.png" width="250" alt="Device info"><br><b>Device</b><br><sub>Specifications and firmware versions read from the unit</sub></td>
  </tr>
</table>

## Features

| | |
|---|---|
| **Control** | Power, seven modes (heating, cooling, auto, hot water and their combinations), water set-point within the limits the installation allows, silent mode. |
| **Live values** | Water in/out and ΔT, flow rate, compressor frequency, discharge and suction temperatures, main and auxiliary expansion valve steps, fan speeds, pump, four-way valve, defrost and protection flags, mains voltage and current. |
| **Efficiency** | Electrical power from voltage × current, heat output from flow × ΔT, COP as a ten-minute average — only counted while the compressor is really working, so standby and defrost do not distort it. |
| **Energy history** | Consumption, average power, produced heat and COP per day, week, month, year and billing period, each compared with the same point of the previous period and marked with how much of the time was actually measured. |
| **Weather compensation** | The water set-point follows the outdoor temperature along a two-point curve (hourly average, so a passing cloud does not move it). |
| **Room trim** | Nudges the water set-point by a few degrees from the measured room temperature instead of switching the unit on and off. |
| **Fault log** | Decodes the fault bitmap into E01–E16 / P01–P14, keeps a dated log and raises a notification when a new code appears. |
| **Background sampling** | A reading every 10–15 minutes with the screen off, re-armed after reboot and app update. |
| **Backup** | Energy log, temperature log and settings to a file of the user's choice (for example Google Drive) through the system file picker — no storage permission. |
| **Firmware** | Shows module and main-board firmware versions and checks for updates (`sdk` build). |
| **Scriptable** | A broadcast interface for `adb`, guarded by a system-level permission, to set the target or trigger a sample from a PC. |

## How it works

```mermaid
flowchart LR
    subgraph App["Android app"]
        UI["MainActivity<br/>4 tabs · UI drawn in code"]
        LINK["PumpLink<br/>live connection while the screen is on"]
        JOB["SampleJob · Arkaplan<br/>one sample every 10–15 min in the background"]
        CORE["Thermo · EnergyLog · Kayit · Ariza<br/>automation · energy · full log · faults"]
        IDS{"Ids<br/>which transport?"}
        UI <--> LINK
        LINK --> CORE
        JOB --> CORE
        LINK --> IDS
        JOB --> IDS
    end

    IDS -- "lite · at home" --> LAN["Tuya.java<br/>protocol 3.4 · TCP 6668"]
    IDS -- "lite · away" --> API["Cloud.java<br/>OpenAPI · HMAC-SHA256"]
    IDS -- "sdk" --> SDK["TuyaRemote<br/>Tuya App SDK"]

    LAN --> HP(("Heat pump<br/>Wi-Fi module"))
    API --> TC["Tuya cloud"]
    SDK --> HP
    SDK --> TC
    TC --> HP
```

Two readers feed the same pipeline: a live connection while the app is on screen, and a scheduled
job when it is not. Every reading goes through the same steps — energy log, fault check, automation,
full log — so the history has no gaps between the two.

Underneath are two interchangeable transports behind two small interfaces (`Remote`, `Firmware`),
resolved by reflection at run time, so the same UI and logic run on either.

### `lite` — no third-party code

A hand-written client for Tuya's **LAN protocol 3.4**: session-key negotiation, AES-128-ECB payloads,
HMAC-SHA256 framing, `DP_QUERY_NEW` and `CONTROL_NEW` ([`Tuya.java`](app/src/main/java/local/isipompasi/Tuya.java),
under 200 lines). If DHCP moves the device, [`PumpLink`](app/src/main/java/local/isipompasi/PumpLink.java)
finds it again from its UDP broadcast. Away from home the same reads and writes go through Tuya
OpenAPI with request signing done by hand ([`Cloud.java`](app/src/main/java/local/isipompasi/Cloud.java)).

The result is an APK of about **200 kB** that uses nothing but the Android framework.

### `sdk` — Tuya App SDK

Adds account sign-in, device pairing (Bluetooth-assisted, with EZ and AP modes as fallbacks), pushed
state updates and firmware queries
through the official SDK. The seven classes that touch the SDK live in their own source set
([`app/src/sdk`](app/src/sdk/java/local/isipompasi)); nothing else in the code base imports it.

### Design choices

- **Plain Java on the framework.** No AndroidX, no Kotlin, no XML layouts: views, charts and the animated house are drawn in code on `Canvas`. The whole core is about 6,000 lines.
- **Derived values are honest about their inputs.** A COP sample is recorded only when the compressor runs, the unit is not defrosting, power is above 300 W and ΔT is at least 0.5 K; period totals state what share of the period was measured.
- **Writes are narrow.** Automation changes one data point (the heating set-point) and nothing else. If the set-point is changed from somewhere else — the wall controller, another app — it pauses itself instead of fighting the change.
- **No secrets in the source.** Device and cloud credentials are injected at build time from a git-ignored file.

## Data points

The device exposes 66 data points. The complete, annotated list — including the formulas
used for power, heat output and COP, and a few findings from the field — is in
**[docs/dp-map.md](docs/dp-map.md)**.

## Building

Requirements: JDK 17 and the Android SDK (platform 35). The Gradle wrapper is included.

```bash
git clone https://github.com/DragonOfDistantLands/tuya-heat-pump-android.git
cd tuya-heat-pump-android
cp secrets.properties.example secrets.properties   # then fill it in
```

**`lite`** needs the device id, the local key and (optionally) the credentials of a Tuya cloud project:

```bash
./gradlew :app:assembleLiteRelease
```

**`sdk`** needs an app registered on the Tuya developer platform: its AppKey and AppSecret, the
security AAR generated for it ([where it goes](app/libs/README.md)), and the signing key whose
SHA-256 was registered there:

```bash
./gradlew :app:assembleSdkRelease
```

Everything specific to an installation lives in `secrets.properties`; see
[`secrets.properties.example`](secrets.properties.example) for each key. Without that file the
project still compiles, which is enough to read and work on the code.

### Command line

```bash
# set the heating water target to 35 °C (accepted range 25–55)
adb shell am broadcast -n com.aslabs.isipompasi/local.isipompasi.Komut -a local.isipompasi.HEDEF --ei c 35

# take and log one sample now
adb shell am broadcast -n com.aslabs.isipompasi/local.isipompasi.Komut -a local.isipompasi.OLCUM
```

The receiver requires `android.permission.DUMP`, which only the adb shell and the system hold.

## Code map

The interface and the code comments are in Turkish, the language of the app's users. This map
gives the English entry points.

| File | Role |
|---|---|
| [`MainActivity`](app/src/main/java/local/isipompasi/MainActivity.java) | The four tabs — Home, Automation, Performance, Settings — and every detail page |
| [`HouseView`](app/src/main/java/local/isipompasi/HouseView.java) | The animated house on the home screen |
| [`CurveView`](app/src/main/java/local/isipompasi/CurveView.java), [`TempChart`](app/src/main/java/local/isipompasi/TempChart.java) | Weather-compensation curve and the 24-hour chart |
| [`PumpLink`](app/src/main/java/local/isipompasi/PumpLink.java) | Background thread that owns the connection, polling and re-discovery |
| [`Tuya`](app/src/main/java/local/isipompasi/Tuya.java) | Tuya LAN protocol 3.4 |
| [`Cloud`](app/src/main/java/local/isipompasi/Cloud.java) | Tuya OpenAPI client |
| [`Ids`](app/src/main/java/local/isipompasi/Ids.java), [`Remote`](app/src/main/java/local/isipompasi/Remote.java), [`Firmware`](app/src/main/java/local/isipompasi/Firmware.java), [`Device`](app/src/main/java/local/isipompasi/Device.java) | Transport selection and its two interfaces; build-time device config |
| [`Thermo`](app/src/main/java/local/isipompasi/Thermo.java) | Weather compensation and room trim |
| [`EnergyLog`](app/src/main/java/local/isipompasi/EnergyLog.java) | Energy log, period totals, COP |
| [`Kayit`](app/src/main/java/local/isipompasi/Kayit.java) | Full log: every data point of every sample as one JSON line |
| [`Ariza`](app/src/main/java/local/isipompasi/Ariza.java) | Fault decoding, log and notifications |
| [`SampleJob`](app/src/main/java/local/isipompasi/SampleJob.java), [`Arkaplan`](app/src/main/java/local/isipompasi/Arkaplan.java) | Background sampling and its re-arming |
| [`Yedek`](app/src/main/java/local/isipompasi/Yedek.java) | Backup and restore |
| [`Komut`](app/src/main/java/local/isipompasi/Komut.java) | adb broadcast interface |
| [`app/src/sdk`](app/src/sdk/java/local/isipompasi) | Tuya App SDK transport: account, pairing, remote, OTA |
| [`tools/`](tools) | Read-only PowerShell scripts for querying and logging the device from a PC |

## Hardware

Developed and tested against the **Arçelik AHPH-MM10** — a 10 kW R32 monobloc inverter unit with a
Tuya Wi-Fi module speaking protocol 3.4. The app requires Android 12 or later. Units that share the
same Tuya product definition should work as they are; other Tuya heat pumps need their own
[data-point map](docs/dp-map.md).

---

<div align="center">
<sub>Built by <a href="https://github.com/DragonOfDistantLands">DragonOfDistantLands</a>.<br>
An independent project, not affiliated with or endorsed by Tuya or any heat pump manufacturer. Product names belong to their owners.</sub>
</div>
