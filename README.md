# PulsePing

PulsePing LK is a four-tab Android gaming suite: PINGER, BOOST, SENSI, and TOOLS. PINGER shows live response time, jitter, and probe loss around an animated reactor, and probes the selected DNS target every 1.5 seconds using TCP 443/53 and UDP DNS over Android's active network. The foreground monitor holds CPU and Wi-Fi performance locks while running and can be paused, resumed, or stopped from its notification or the PulsePing Quick Settings tile.

BOOST displays current RAM use and battery temperature/health, clears PulsePing's temporary cache, opens the device's radio settings where available, and provides Gaming DND and per-window maximum brightness toggles. Android manages memory belonging to other apps, so PulsePing does not force-stop their processes. DND requires the user to grant notification-policy access in Android settings.

SENSI detects the phone's manufacturer, model, Android version, reported RAM, refresh rate, and screen density, then offers HIGH, NORMAL, and LOW sensitivity/DPI estimates, copyable profiles, and three local save slots. TOOLS contains live device/network diagnostics, a parallel UDP/53 DNS speed scan, copyable esports names and symbols, colored bio templates, and a pre-game checklist.

PulsePing does not create a VPN or intercept game traffic. Direct network-bound probes and wake locks cannot prevent carrier congestion, radio handoffs, operating-system shutdowns, or every connection drop, and they increase battery use. Some networks block the selected probe types; a timeout does not always mean the host or internet is offline. Removing VPN and other unneeded permissions does not guarantee a particular Play Protect classification; only Google can determine that classification.

LevelPlay banner ads appear above the bottom navigation. Interstitials may be shown on BOOST, SENSI, and TOOLS tab changes and when stopping the monitor, with a shared 45-second cooldown. Release signing credentials are read from `PULSEPING_RELEASE_STORE_FILE`, `PULSEPING_RELEASE_STORE_PASSWORD`, `PULSEPING_RELEASE_KEY_ALIAS`, and `PULSEPING_RELEASE_KEY_PASSWORD` (or the matching `pulsepingRelease...` Gradle properties). Without those values, Gradle release outputs are unsigned; the GitHub workflow signs the release APK with `apksigner`. For production releases, configure a private keystore and use a Play App Signing upload key.

To configure the workflow, create the repository Actions secrets listed above. Set `PULSEPING_RELEASE_KEYSTORE_BASE64` to a base64-encoded keystore containing the `pulseping` alias (for example, on Linux, `base64 -w0 app/release.jks`), and set the two password secrets to that keystore's store and key passwords. Keep `app/release.jks` and any local signing environment file out of Git. Pushes and pull requests with the secrets build signed release artifacts; pull requests without access to the secrets build a debug APK instead.

## Build an APK on GitHub

1. Create a GitHub repository and upload the project files, keeping their directory structure.
2. Open the repository's **Actions** tab and allow workflows to run if GitHub asks.
3. Open the latest **Build Android APK and AAB** run and wait for it to finish.
4. In that run's **Artifacts** section, download **pulseping-signed-apk** and extract `pulseping-signed.apk`.
5. Transfer the APK to an Android device and install it. You may need to allow installation from the app used to open the APK.

The workflow builds a release APK and Android App Bundle on each push and can also be started manually with **Run workflow**. Pull requests without signing secrets build a debug APK so forks can still be validated safely.