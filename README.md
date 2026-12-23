<p align="center">
  <img src="docs/assets/favicon.svg" width="56" height="56" alt="">
</p>
<h1 align="center">FlowPilot</h1>
<p align="center">
  <strong>Hotspot rules and place search for Android</strong><br>
  <a href="https://github.com/narauone">@narauone</a> · Development fork
</p>

<p align="center">
  <a href="https://github.com/narauone/flowpilot/actions/runs/51349459438/artifacts/17670672150"><img alt="Download FlowPilot Dev build 19 for the mobile network trigger" src="https://img.shields.io/badge/5G_trigger-Dev_APK-176B55?style=flat-square&amp;labelColor=202B36" height="22"></a>
  &nbsp;
  <a href="https://github.com/emi-ran/flowpilot/releases/latest"><img alt="Download the official FlowPilot release" src="https://img.shields.io/badge/Upstream-APK-285AA6?style=flat-square&amp;labelColor=202B36" height="22"></a>
</p>

<p align="center">
  <img src="https://raw.githubusercontent.com/emi-ran/flowpilot/v2.6.0/assets/screenshots/en/home_screen.png" width="23%" align="middle" alt="FlowPilot Automations screen with the engine active">
  &nbsp;
  <img src="https://raw.githubusercontent.com/emi-ran/flowpilot/v2.6.0/assets/screenshots/en/create_screen.png" width="26%" align="middle" alt="New automation with empty When, Conditions and Do sections">
  &nbsp;
  <img src="https://raw.githubusercontent.com/emi-ran/flowpilot/v2.6.0/assets/screenshots/en/settings_screen.png" width="23%" align="middle" alt="Settings with Run history, Export backup, Import backup and Share all rules">
</p>
<p align="center"><sub>Automations · Rule editor · Settings &nbsp; / &nbsp; v2.6.0</sub></p>

## A hotspot that follows 5G

My mobile plan in India gives me unlimited 5G but a daily allowance on 4G. When my phone drops to LTE, my laptop keeps downloading. Mobile data stays on, so a rule that watches the data switch never fires.

The new trigger follows the active data SIM. In FlowPilot Dev, choose **When → Network → Mobile network type changed** and create two rules.

| From | To | Do |
| :--- | :--- | :--- |
| 5G (NSA or SA) | 4G/LTE | **Turn Hotspot off** |
| 4G/LTE | 5G (NSA or SA) | **Turn Hotspot on** |

You can also select 2G, 3G, 5G NSA or 5G SA individually. The trigger waits two seconds for a stable reading. It ignores duplicates and starts fresh when you switch data SIMs.

> Android can display 5G NSA while the 5G radio is idle. Check your plan’s tethering terms before relying on the indicator for billing.

[Review the trigger in PR #122](https://github.com/emi-ran/flowpilot/pull/122) · [Build 19 checks](https://github.com/narauone/flowpilot/actions/runs/51349459438)

## Install

**Network trigger** · [Download FlowPilot Dev (build 19)](https://github.com/narauone/flowpilot/actions/runs/51349459438/artifacts/17670672150). Sign in to GitHub, extract the ZIP and install `app-debug.apk` alongside the official app. The ZIP expires March 23, 2027. [Feature branch](https://github.com/narauone/flowpilot/tree/feature/mobile-network-type-trigger) · [Build history](https://github.com/narauone/flowpilot/actions/workflows/ci.yml?query=branch%3Afeature%2Fmobile-network-type-trigger)

- **Network detection** needs Android 12+ and Phone permission.
- **Hotspot control** needs Android 16+ and a running [Shizuku](https://shizuku.rikka.app/guide/setup/) service. Authorize **FlowPilot Dev** in Shizuku.

**Maps, device triggers and backup fixes** · [Install the official release](https://github.com/emi-ran/flowpilot/releases/latest).

## What landed in FlowPilot 2.5.0

[Merged PR #111](https://github.com/emi-ran/flowpilot/pull/111) · [Release notes](https://github.com/emi-ran/flowpilot/blob/v2.6.0/CHANGELOG.md#250---2026-12-20)

**Silence your phone at the library.** Share the library’s pin from Google Maps to FlowPilot, choose **Entered location area**, then tap **Use shared Maps link**. Confirm the pin and add **Sound profile: Silent**. You can also search by name with Android or OpenStreetMap without an API key.

**Detect Wi-Fi power changes.** The *Wi-Fi turned on* trigger fires even if the phone never joins a network. I also added hotspot state detection, device lock checks and targets for brightness, volume and screen timeout.

**Start with an empty rule.** Choose your first trigger without deleting a default one. The editor also rechecks background location access when you return from Android Settings.

**Backup and sharing.** I fixed a crash after tapping **Continue** during export, import or sharing. Android’s file picker lets you choose where to save or restore a backup.

---

[FlowPilot](https://github.com/emi-ran/flowpilot) by [@emi-ran](https://github.com/emi-ran) and contributors · [Original screenshots](https://github.com/emi-ran/flowpilot/tree/v2.6.0/assets/screenshots/en) · [GPL-3.0](LICENSE)
