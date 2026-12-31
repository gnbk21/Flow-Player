# Flow Player 0.3.0 · Public preview

Install **Flow-Player-0.3.0.apk** on Android 7.1 or later. The public package is `io.github.gnbk21.flowplayer`, version code 9. It installs separately from the private preview and Just Player Pro. Keep any private installation that contains downloads or preferences you need. Pair the new app independently.

## What's included

- A library-first launch with local media access, an adaptive navigation rail or bottom bar, a themed launcher icon, Material 3 Expressive controls, focus feedback, system color support and reduced motion.
- Local playback, Media3 and mpv, server pairing, progress, poster browsing, queue management, a playback transfer workflow and device-specific permissions.
- Verified offline copies, export, optional progress sync with conflict review and optional recovery from a matching complete copy. In **More → Offline**, enable sync before downloading to enroll a copy. Return to the library to sync. Use **Sync now** to review a conflicting position.
- Saved subtitle timing with an optional correction from a chosen point. Some controls and translations still follow the inherited player layout.

## Verification and limitations

259 JVM tests passed. Four live-service tests were skipped. Release and debug lint found no errors. The APK passed signature and ZIP checks. All 16 native libraries on each 64-bit architecture passed the 16 KiB load segment check. Six of 16 on each 32-bit architecture have smaller alignment. Prefer a 64-bit device.

Physical devices, long movies, TV remotes, Cast, live providers, background restrictions, TalkBack, and playback transitions between Wi-Fi and mobile data remain unverified. The independent peer engine is a lab experiment and is excluded. Use Flow Server 1.9 for connected features. Initial pairing over HTTP is session-only. Use a trusted network.

The public APK certificate SHA-256 is `33ebdcf047ab56b11fccf38ea9aea78dd4d0cde27a1dc3422e44108c66436d2f`.

Source and license are available at [the tagged revision](https://github.com/gnbk21/Flow-Player/tree/v0.3.0). This preview is distributed through GitHub Releases.
