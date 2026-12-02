# PulsePing

PulsePing LK is a cyber-grid Android gaming network and sensitivity suite, with neon status lighting, a rotating dual-ring reactor, and animated probe shockwaves. Its PINGER tab probes a selected host every 2, 5, or 10 seconds and displays response time, jitter, and session packet loss. The foreground monitor can also be paused, resumed, or stopped from its low-importance notification or the PulsePing Quick Settings tile.

The SENSI tab detects the phone's manufacturer, model, Android version, reported RAM amount and tier, refresh rate, and screen density, then offers tailored HIGH, NORMAL, and LOW sensitivity/DPI estimates. You can compare another device profile and reset to the detected phone; three profiles can be saved locally. TOOLS includes live network/device diagnostics, copyable nicknames, and a pre-game checklist. LevelPlay provides a banner and interstitial placements in SENSI and TOOLS; interstitials have a 35-second cooldown, and PINGER does not show full-screen ads.

The foreground monitor uses short TCP/UDP connectivity probes and holds CPU/Wi-Fi locks while running; a one-time optional battery-optimization exemption prompt is available when monitoring starts. These measures increase battery use and cannot prevent carrier congestion, radio handoffs, operating-system shutdowns, or every connection drop. Android 15 and later may also limit cumulative background time for data-sync foreground services, at which point PulsePing stops the monitor cleanly. Android's `InetAddress.isReachable` can use ICMP or a platform fallback, and some networks block these probes. Results depend on the device, network, and destination; a timeout does not always mean the host or internet is offline.

## Build an APK on GitHub

1. Create a GitHub repository and upload the project files, keeping their directory structure.
2. Open the repository's **Actions** tab and allow workflows to run if GitHub asks.
3. Open the latest **Build Android APK and AAB** run and wait for it to finish.
4. In that run's **Artifacts** section, download **PulsePing-Release**. Extract the archive to get `app-release.apk` and `app-release.aab`.
5. Transfer the APK to an Android device and install it. You may need to allow installation from the app used to open the APK.

The workflow builds a release APK and Android App Bundle on each push and pull request, and can also be started manually with **Run workflow**. CI generates a temporary signing key so builds are reproducible; configure a private, persistent Play App Signing upload key for production releases instead.