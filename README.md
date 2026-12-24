<p align="center">
  <img src="assets/readme/coverage.svg" width="100%" alt="FlowPilot — open-source Android automation with on-device rules and no root required.">
</p>

<p align="center">
  <a href="https://github.com/emi-ran/flowpilot/releases/latest"><strong>Download official APK</strong></a> &nbsp; · &nbsp;
  <a href="https://github.com/narauone/flowpilot/actions/runs/51349459438/artifacts/17670672150">Try my development build</a>
</p>

## Meet FlowPilot

[FlowPilot](https://github.com/emi-ran/flowpilot) is a free, open-source automation app for Android 8 and newer, originally created by [emi-ran](https://github.com/emi-ran). It lets you build routines that react to what happens on your phone, without needing root or a cloud account.

<p align="center">
  <a href="assets/readme/app-overview.webp">
    <img src="assets/readme/app-overview.webp" width="100%" alt="Three FlowPilot app screens: Automations dashboard, rule editor with When, Conditions and Do sections, and the ready-to-use preset library.">
  </a>
</p>
<p align="center"><sub>Real app screenshots from <a href="https://github.com/emi-ran/flowpilot/tree/v2.6.0/assets/screenshots/en">FlowPilot v2.6.0</a></sub></p>

Create a routine with **When → Conditions → Do**. For example, when your battery reaches 100% while charging, show a notification and play a sound. Start from scratch or choose a built-in preset.

- **Flexible automation** — react to schedules, battery levels, notifications, connectivity, location and device events.
- **System actions without root** — use Shizuku for supported privileged controls such as mobile data and airplane mode.
- **Privacy and battery efficiency** — no analytics or cloud accounts, with listeners enabled according to the needs of active rules.
- **Native Android experience** — Material 3 interface, reusable presets and import, export and encrypted backups.

## My contributions

This fork documents my additions and fixes to FlowPilot, with the goal of contributing them back to the original project.

### Mobile network type changed

[PR #122](https://github.com/emi-ran/flowpilot/pull/122) · Merged upstream · Awaiting official release

On my mobile plan in India, 5G data is unlimited and 4G has a daily cap. My laptop keeps downloading when my phone falls back to LTE. Since mobile data stays on, I added a trigger that detects changes in mobile network type and lets FlowPilot react automatically.

#### Two rules for one hotspot

In **FlowPilot Dev**, choose **When → Network → Mobile network type changed**. Set **5G (NSA or SA) → 4G/LTE** to turn the hotspot off. Reverse the direction in a second rule to turn it back on.

<p align="center">
  <picture>
    <source media="(prefers-reduced-motion: reduce)" srcset="assets/readme/network-rules.svg">
    <img src="assets/readme/network-rules.gif" width="100%" alt="Illustration of two rules: 5G to LTE turns the hotspot off after a stable change. LTE to 5G turns it back on.">
  </picture>
</p>
<p align="center"><sub>Illustration of the configured rules · <a href="assets/readme/network-rules.svg">Static diagram</a></sub></p>

The trigger follows the active data SIM. It waits two seconds for a stable change, ignores repeated readings and starts fresh when you switch SIMs. You can also pick 2G, 3G, 5G NSA or 5G SA individually.

> Android can display 5G NSA while the 5G radio is idle. The indicator alone can’t tell you how your carrier bills tethering.

#### Try the network trigger

1. Sign in to GitHub and [download build 19](https://github.com/narauone/flowpilot/actions/runs/51349459438/artifacts/17670672150). Extract the ZIP and install `app-debug.apk` alongside the official app.
2. Grant **Phone** permission for network detection on Android 12+.
3. For hotspot control on Android 16+, start [Shizuku](https://shizuku.rikka.app/guide/setup/) and authorize **FlowPilot Dev**. Keep Shizuku running while the rules are enabled.

<sub>ZIP expires March 23, 2027 · <a href="https://github.com/emi-ran/flowpilot/pull/122">PR #122</a> · <a href="https://github.com/narauone/flowpilot/tree/feature/mobile-network-type-trigger">Source</a> · <a href="https://github.com/narauone/flowpilot/actions/runs/51349459438">Checks</a></sub>

### Already in the official app

My earlier contributions shipped in **FlowPilot 2.5.0** through [PR #111](https://github.com/emi-ran/flowpilot/pull/111). [Install the official release](https://github.com/emi-ran/flowpilot/releases/latest) for these changes.

**Start with a blank rule.** The editor used to select *App opened* for every new automation. Now you choose the first trigger yourself.

<p align="center">
  <img src="assets/readme/editor.webp" width="100%" alt="Editor comparison. The old When section had App opened selected. The new one has an empty Add trigger control aligned with Add condition and Add action.">
</p>

**Use a place by name.** Share a library pin from Google Maps, choose **Entered location area → Use shared Maps link**, confirm the pin and add **Sound profile: Silent**. You can also search by name with Android or OpenStreetMap without an API key.

**Watch the Wi-Fi switch.** Trigger a rule as soon as Wi-Fi turns on, even if the phone never joins a network. Other additions include hotspot and lock states, brightness, volume and screen timeout.

**Permission and backup fixes.** The editor rechecks location access when you return from Android Settings. I also fixed a crash that affected export, import and sharing after tapping **Continue**.

---

Fork by [@narauone](https://github.com/narauone) · [FlowPilot](https://github.com/emi-ran/flowpilot) by [@emi-ran](https://github.com/emi-ran) and contributors · [GPL-3.0](LICENSE)

<sub>Editor screenshots cropped from the <a href="https://github.com/narauone/flowpilot/blob/4a681d34e93182ce5383883b328228f2d177f2e8/assets/screenshots/en/create_screen.png">earlier editor</a> and <a href="https://github.com/emi-ran/flowpilot/blob/v2.6.0/assets/screenshots/en/create_screen.png">FlowPilot v2.6.0</a>.</sub>
