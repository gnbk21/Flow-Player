# Flow Player

An Android video player for local files, direct streams and [Flow Server](https://github.com/gnbk21/TorrServer-Flow). The **flow** branch carries this fork. The **main** branch tracks the upstream baseline at fork creation.

[Download the 0.3.1 Android preview](https://github.com/gnbk21/Flow-Player/releases/tag/v0.3.1) · [Preview notes](RELEASE_0_3_1.md) · [Build instructions](#build) · [Third-party notices](THIRD-PARTY-NOTICES.md)

## First run

- Open **Flow Player**. Choose **Open local media** for files on the device. A Flow login is optional.
- To use Flow Server 1.9, open **Connect phone → Flow Player devices** in the server dashboard and generate a pairing code. In the app, choose **Connect to Flow Server** and enter the displayed address and code. Confirm the device ID and required permissions on the server.
- **Watch** contains resume and recent items. **Browse** has filters and a poster view. **Queue** supports reordering with edit permission. **Offline** contains saved copies and export actions.
- Open **More** for navigation, library appearance, offline preferences and device settings. Device-specific controls include the startup page, system colors, contrast and reduced motion.

## Privacy and compatibility

Use HTTP only on a trusted LAN. Persistent pairing requires a trusted HTTPS connection. Do not post a pairing code, signed URL or device credential in an issue. Revocation prevents new remote actions. Downloads already saved on the device can remain playable. Removing the app erases its private files.

The public package is `io.github.gnbk21.flowplayer`. Private builds have a separate application ID and signing identity. They can coexist and do not share app-private files. This fork has no bundled third-party OAuth credentials. Some upstream services need separate setup or are unavailable. The app does not start a standalone torrent engine.

## Build

Use JDK 21, the checked-in Gradle wrapper, Android SDK 34 and 37.0, build tools 36.0.0 and NDK 29.0.14206865. From the repository root on Windows run

```powershell
.\gradlew.bat :app:testLatestUniversalDebugUnitTest :app:assembleLatestUniversalDebug :app:lintLatestUniversalDebug
.\gradlew.bat -PflowExternalSigning :app:assembleLatestUniversalRelease :app:lintLatestUniversalRelease
```

On Linux or macOS use `./gradlew`. Without local signing properties the second command produces an unsigned release for external signing. Sign your own distribution with your own key and identity. A community build cannot update an official signed installation. The separate lab experiment is excluded from all APK variants.

## Attribution

Flow Player is a modified fork of [Just Player Pro v5.5.0](https://github.com/Zain-Imam/just-player-pro/tree/c4f6d3475e52d6eef1bd8bac49f78b8d29bf9918), based on Just Player. It retains upstream authorship, [GPLv3 license](LICENSE) and [dependency licenses](licenses). See the [upstream project description](UPSTREAM-README.md) for its original documentation. Please report Flow changes to this fork.
