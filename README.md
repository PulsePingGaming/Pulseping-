# PulsePing

PulsePing LK is a cyber-grid Android gaming network and sensitivity suite, with neon status lighting, a rotating dual-ring reactor, and animated probe shockwaves. Its PINGER tab probes a selected host every 2, 5, or 10 seconds and displays response time, jitter, and session packet loss. The foreground monitor can also be paused, resumed, or stopped from its low-importance notification or the PulsePing Quick Settings tile.

The SENSI tab detects the phone's manufacturer, model, Android version, reported RAM amount and tier, refresh rate, and screen density, then offers tailored HIGH, NORMAL, and LOW sensitivity/DPI estimates. You can compare another device profile and reset to the detected phone; three profiles can be saved locally. TOOLS includes live network/device diagnostics, copyable nicknames, and a pre-game checklist. LevelPlay provides a banner placement and interstitials in SENSI and TOOLS; interstitials share a 45-second cooldown and also trigger when stopping the monitor.

Starting the stabilizer asks Android for VPN permission. PulsePing assigns Android's DNS resolver a private tunnel endpoint (`10.0.0.1`) and forwards its IPv4 DNS requests over protected UDP sockets to `1.1.1.1`, falling back to `8.8.8.8`; game and other application traffic is not routed through the VPN. This avoids routing all protocols to the public DNS server IPs through the tunnel. It sends a DNS keep-alive probe every 30 seconds. This does not guarantee lower latency, and DNS behavior depends on the device, game, and network.

The foreground monitor and DNS tunnel hold CPU/Wi-Fi locks while running, which increases battery use. PulsePing does not request battery-optimization exemptions. The locks cannot prevent carrier congestion, radio handoffs, operating-system shutdowns, or every connection drop. Android 15 and later may limit cumulative background time for data-sync foreground services, at which point PulsePing stops the ping monitor cleanly. Android's `InetAddress.isReachable` can use ICMP or a platform fallback, and some networks block these probes. Results depend on the device, network, and destination; a timeout does not always mean the host or internet is offline. Removing permissions does not guarantee a particular Play Protect classification.

LevelPlay banner ads appear above the bottom navigation, and interstitials are requested in SENSI and TOOLS and when stopping the monitor, with a shared 45-second cooldown. Release signing credentials are read from `PULSEPING_RELEASE_STORE_FILE`, `PULSEPING_RELEASE_STORE_PASSWORD`, `PULSEPING_RELEASE_KEY_ALIAS`, and `PULSEPING_RELEASE_KEY_PASSWORD` (or the matching `pulsepingRelease...` Gradle properties). Without those values, release outputs are unsigned. The CI workflow generates a temporary, randomly credentialed key; use a private, persistent Play App Signing upload key for production releases.

## Build an APK on GitHub

1. Create a GitHub repository and upload the project files, keeping their directory structure.
2. Open the repository's **Actions** tab and allow workflows to run if GitHub asks.
3. Open the latest **Build Android APK and AAB** run and wait for it to finish.
4. In that run's **Artifacts** section, download **PulsePing-Release**. Extract the archive to get `app-release.apk` and `app-release.aab`.
5. Transfer the APK to an Android device and install it. You may need to allow installation from the app used to open the APK.

The workflow builds a release APK and Android App Bundle on each push and pull request, and can also be started manually with **Run workflow**.