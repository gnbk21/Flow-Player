# Flow Player 0.2.x · First public preview plan

Start from the [private prototype](FLOW-PRIVATE.md) at `e61186b`, derived from [Just Player Pro v5.5.0](https://github.com/Zain-Imam/just-player-pro/tree/c4f6d3475e52d6eef1bd8bac49f78b8d29bf9918). Keep its commit fixed for this milestone. Preserve upstream history, GPLv3 terms, notices and buildable source. The app remains private until the Server 1.8 launch and separate preview approval.

## Current boundary

[FlowCapabilities](app/src/main/java/com/brouken/player/FlowCapabilities.java) checks the server response after manual approval in the 0.2.2 private build. Settings → Connect to Flow Server accepts a root address and one-use code. Compare the displayed ID before granting access in Flow. The player keeps an in-memory credential, checks the server instance before authenticated calls and drops the credential on 401. Disconnect here clears the local association. Revoke in Flow to invalidate issued media links. The library offers search, file selection, Continue Watching, Queue and History. The shared Media3 listener also receives mpv adapter events. Pending reports are bounded in memory and conflicts stop reporting. Test both engines on hardware before publication.

The separate 0.2.1 private build handles expired player links and limits error reports to status and exception types. Its server fix works independently. No automatic update or public APK has been published.

| Server response | Intended behavior |
| --- | --- |
| Missing, malformed or incompatible | Keep file and URL playback. Explain unavailable connected actions. |
| Flow 1.7, file handoff only | Keep guest links scoped to one file. Never infer personal progress. |
| Pairing advertised, incomplete support | Show approved connection options. Disable sync until both sessions and progress are present. |
| Version 1, paired_devices true, sessions and progress advertised | Verify server and current device permission before opening a personal session. |

Use the server's `docs/development/continuity/openapi.json` and `pause-rewind.json` together. Pin their tested server commit before release. Discovery results, feature flags and reachability never authorize access.

## Implementation sequence

1. **Connection.** After the server approval protocol lands, add a connection indicator, server chooser, profile and disconnect controls. Verify identity before any saved credential is sent. Resolve the advertised port. Prefer the last verified endpoint and retry with bounded discovery. Cancel stale callbacks. Never start playback merely by joining Wi-Fi.
2. **Pairing.** Use an approved QR or one-use manual code. Show the server identity and requested scopes. Store durable grants using Android Keystore protection only on a verified secure channel. Keep warned LAN HTTP access in memory for at most eight hours or server restart. On revocation clear dependent access and pending writes. Guest QR playback and ordinary local files work without pairing.
3. **Progress.** Bind a session to one server, profile, device and file. Translate confirmed Media3 and mpv positions to original milliseconds. Keep a single active listener through engine changes, renewals and seeks. Emit every 15 seconds of active play and on confirmed seek, pause, end or graceful exit. Persist a bounded ordered offline queue. Reconcile revisions before retrying and discard unauthorized events. Never block playback on reporting.
4. **Native library.** Add Continue Watching, search within authorized library pages, one Resume per title, Up Next, episode picker, queue, history, audio and saved English captions. Respect edition boundaries and per-file timing corrections. Retain the local player when the server disappears. Offer source choice only for verified matching files.
5. **Private storage work.** Prove interrupted job recovery, partial-file verification, cancellation, storage pressure and lifecycle cleanup behind an internal gate. Keep native components app-private and reviewed. Public magnet playback, standalone torrents and automatic switching are 0.3.x work.

## Release gates

- Test the same phone pause at 42:17, PC takeover and rewind to 37:00 on each supported engine. Include an offline retry, failed seek, app death, server restart, VPN, changed port, duplicate names, replaced server, revoked credentials and account change. A hard kill restores at most a confirmed durable checkpoint.
- Use the [build instructions](FLOW-PRIVATE.md) for debug verification. Test physical minimum and current Android levels, supported ABIs, 16 KB page sizes, release variants, coexistence with stock Pro and the older optional Flow app. Verify the package `io.github.gnbk21.flowplayer` and unique increasing version codes across ABI and legacy variants.
- Prepare a dedicated `gnbk21/Flow-Player` repository. Review history, upstream workflows, redirects, issue templates, README, privacy and notices before public exposure. Keep the upstream remote read-only. Keep upstream self-updates disabled. Any Flow update needs explicit installation and verified source, package, signature and newer version code.
- Require production signing outside source control. Fail closed when unavailable. Never use the upstream debug keystore for distribution. Publish signed APKs, certificate fingerprint, checksums, provenance, supported server versions, installation, known limitations and rollback instructions in a dedicated GitHub prerelease. No Google Play launch or stable update channel until separately qualified.
