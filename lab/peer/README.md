# Private reader experiment

This source is separate from all Gradle application variants. It registers no intent handlers, services, permissions, listeners or production player preferences. No native torrent engine is included in the Android preview.

## Repeat the host check

From the Flow-1.9 directory, use a JDK with the local binding probe.

```powershell
$jar = 'Candidate/native-check/libtorrent4j-2.1.0-39.jar'
javac -encoding UTF-8 -cp $jar -d Build8/classes (Get-ChildItem Player/lab/peer/*.java -File).FullName
java -ea -cp "Build8/classes;$jar" flow.lab.ReaderCheck
```

The deterministic check exercises cancellation, a shared boundary, a short piece, EOF, and closure. It doubles as a compile check against the Java binding. It does not load JNI.

## Before enabling Android peer playback

Use two owned MKV clips and an empty, private test directory. The first clip must end on a 256 KiB boundary, and each must be at most 512 MiB. LoopbackFixture.descriptor builds a private v1 metainfo document with no tracker URLs. A separate local seed fixture must already be running on loopback on the same device. The receiver pins both interfaces to IPv4 loopback, disables DHT, LSD, PEX and port mapping, sets a two-connection limit and caps upload. The adapter requires native piece availability and compares the data read from disk against the fixture piece digest. It reads at most one piece per request.

On Android, verify that no other network interface carries traffic, that only the selected file is prioritized, that cancellation releases the final session and that local media never initializes JNI. Repeat with both decoders and PC offline before considering a private in-app switch. Normal torrent intake, magnets, a production route policy, shared on-disk boundary pieces and an mpv adapter need separate work. Keep the adapter disabled until those checks have evidence.
