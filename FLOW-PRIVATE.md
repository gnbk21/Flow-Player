# Flow Player 0.2.0 private preview

In Playback, keep Adaptive buffering enabled for network video. Media3 retains up to five seconds of backward samples for on-demand streams. Both engines raise the restart threshold after repeated stalls and reduce it after a quiet minute. Where available, bitrate and memory estimates limit the goal. An exhausted Media3 loading budget still permits playback. Live and local media bypass this recovery policy.

Enable Playback diagnostics to compare the one-minute graph against Flow's detailed diagnostics using the clocks on both devices. The graph stays on this device. Each sample is one second, the height caps at 30 seconds of buffer, and red marks waits. From left to right the text shows time, engine, current buffer, requested startup time, rebuffer count and total duration, seek count and latest duration, then dropped frames when supplied by the engine. Startup measures time until reported playback, without a guarantee of visible output. The counters exclude deliberate seeks and time paused by the viewer. Counters restart when the player is rebuilt. Turn the overlay off after testing.



This branch starts at Just Player Pro [v5.5.0](https://github.com/Zain-Imam/just-player-pro/tree/c4f6d3475e52d6eef1bd8bac49f78b8d29bf9918). GitHub's stable release at kickoff was published 17 December 2026. The unchanged tag was built and tested first. Preserve the upstream remote, source history, GPLv3 license, dependency notices and licenses directory. The original README describes upstream behavior.

## Build a test APK

Use Java 21, the checked-in Gradle 9.3.1 wrapper, Android SDK platforms 34 and 37.0, build tools 36.0.0 and NDK 29.0.14206865. Gradle reports that AGP 9.1.0 was tested through 36.1. This branch requests the explicit 37.0 target. The unchanged tag needed the equivalent compile target via an external initialization script in this environment. No dependency version changes were needed.

Set ANDROID_HOME, ANDROID_USER_HOME and GRADLE_USER_HOME to the isolated SDK, private debug home and Gradle cache. From the repository root run

```powershell
.\gradlew.bat --max-workers=3 :app:testLatestUniversalDebugUnitTest :app:assembleLatestUniversalDebug
```

Find the universal debug APK under app/build/outputs/apk. Preserve the private debug home to upgrade the same preview install. Only the owner should manage release signing. The upstream example debug keystore in the history is unused. The preview uses io.github.gnbk21.flowplayer.debug and does not inherit stock accounts. The universal 0.2.0 preview uses version code 2. Advance monotonically for future universal builds and reserve an explicit range before mixing ABI-specific packages. Release variants are disabled without a separate signing configuration. Do not distribute a debug APK publicly.

## What to try

1. Install the private APK alongside stock Pro. Use the system file picker or open a network video first. Compare Media3 and mpv where supported. Test rotation, seeking, subtitles, audio, backgrounding and resume.
2. In the Flow Server personal preview, tap Play on phone. Scan the QR, select Flow Player · Private, then tap Play. Check the selected file, sound and actual subtitle text. The older Flow Player (legacy) choice uses a different package.
3. Go to Settings → About → Find Flow servers. This runs an opt-in 12-second scan, bounds pending resolutions and stops on dismissal or backgrounding. It displays unverified addresses only. No automatic credentials, connection or profile pairing. Confirm the endpoint against the PC or use a QR. A LAN server needs Bonjour enabled and reachable multicast.

OAuth IDs, stock app updates, downloadable yt-dlp runtime installation and upstream publication workflows are disabled. The optional website extractor is unavailable in this build. Preserve existing player behavior when discovery is unused. This private prototype has no embedded torrent engine. No hosting or public release was performed.
