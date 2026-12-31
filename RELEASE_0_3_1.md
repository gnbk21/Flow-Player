# Flow Player 0.3.1 · Public preview

**Install Flow-Player-0.3.1.apk over the public 0.3.0 preview.** Keep your existing installation and app data. This update uses the same application ID and signing certificate, with version code 10. The private build uses a separate identity.

## Startup fix

Flow Player 0.3.0 could close before the library appeared. Blending two solid theme colors could produce an alpha value of 254. Android requires 255 when calculating text contrast. The library, local media screen, buttons and artwork placeholders now preserve solid colors during blending. Deliberately translucent overlays still use their original opacity.

## Verification

The published 0.3.0 crash was reproduced on an Android 17 x86-64 emulator. The signed 0.3.1 update launched successfully over it. Fresh launch, light and dark modes, the More screen and the wide navigation layout passed. Two new Android regression tests cover contrast and library recreation. 259 JVM tests passed and four live-service tests were skipped. Both lint checks finished with warnings and no errors.

Physical phones and TV devices, extended playback, live providers and device-specific background restrictions remain unverified. The [0.3.0 preview features and limits](https://github.com/gnbk21/Flow-Player/blob/v0.3.0/RELEASE_0_3_0.md) still apply. Flow Server 1.9.0 requires no changes.

APK SHA-256 is `ca70e2aa0da11d60637526e317486998dcf2cc81e27d987c1ed4621cbbedb15b`.
