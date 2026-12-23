<p align="center">
  <img src="assets/readme/coverage.svg" width="100%" alt="FlowPilot for Android. Turn the hotspot on when 5G returns and off when the phone drops to LTE.">
</p>

<p align="center">
  <a href="https://github.com/narauone/flowpilot/actions/runs/51349459438/artifacts/17670672150"><strong>Download FlowPilot Dev</strong></a> &nbsp; · &nbsp;
  <a href="https://github.com/emi-ran/flowpilot/releases/latest">Official release</a>
</p>

On my plan in India, 5G is unlimited and 4G has a daily cap. My laptop keeps downloading when my phone falls back to LTE. Since mobile data stays on, I added a trigger to [FlowPilot](https://github.com/emi-ran/flowpilot) that detects the change in network type.

## Two rules for one hotspot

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

### Try the network trigger

1. Sign in to GitHub and [download build 19](https://github.com/narauone/flowpilot/actions/runs/51349459438/artifacts/17670672150). Extract the ZIP and install `app-debug.apk` alongside the official app.
2. Grant **Phone** permission for network detection on Android 12+.
3. For hotspot control on Android 16+, start [Shizuku](https://shizuku.rikka.app/guide/setup/) and authorize **FlowPilot Dev**. Keep Shizuku running while the rules are enabled.

<sub>ZIP expires March 23, 2027 · <a href="https://github.com/emi-ran/flowpilot/pull/122">PR #122</a> · <a href="https://github.com/narauone/flowpilot/tree/feature/mobile-network-type-trigger">Source</a> · <a href="https://github.com/narauone/flowpilot/actions/runs/51349459438">Checks</a></sub>

## Already in the official app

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
