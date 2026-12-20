# Android App Profiler (JSON Report)

Date: 2026-12-20
Status: Approved design

## Goal

Add an on-device profiler to the Compose Android app: explicit Start/Stop
sampling sessions capturing rendering, link, and CPU/memory metrics, with
export of a proper versioned JSON report.

## Scope

In scope:

- `PROF` chip in the header opens a profiler dialog (Start/Stop, live
  metrics, Export).
- Sampling only while a session is active; zero overhead in normal play.
- Rendering frame-time percentiles via `OnFrameMetricsAvailableListener`.
- Link metrics from per-PONG RTT samples recorded by the client while
  sampling (bounded ring, small isolated addition to `net/GyroWheelClient`).
- Network history: timestamped RTT samples, link/server events, and
  latency-spike detections annotated with the drive context at that
  moment (angle, pedals, buttons, speed, stream/resume state).
- CPU/memory snapshots; device/app/protocol context.
- JSON export: file in the app external-files dir + Share (FileProvider)
  + Copy-to-clipboard. Built with `org.json` (no new dependencies).

Out of scope:

- Always-on/background profiling, cloud upload, charts/graphs in UI.
- Bridge-side profiling (the link section uses phone-observed data:
  sent packets, received PONGs, RTT samples).
- Persisting sessions across process death.

## Architecture

### Files

- Create `profiler/ProfilerSession.kt` — session state machine
  (idle/recording), frame-metrics listener registration, metric
  accumulation, snapshot computation, JSON building. Pure logic plus
  Android framework calls (`Debug`, `Runtime`, `ActivityManager`,
  `Window.OnFrameMetricsAvailableListener`); no Compose types.
- Create `ui/ProfilerDialog.kt` — Compose dialog: Start/Stop button,
  live metric rows (updated ~2x/s while recording), Export buttons
  (Share / Copy / file path display).
- Modify `net/GyroWheelClient.kt` — add `recordRtt: Boolean` (default
  false), a bounded ring buffer of RTT samples (max 600, each
  `sampleMs: Float`), and `pongCount: Long`. Recording happens in the
  existing PONG path only when `recordRtt` is true; EMA behavior
  unchanged.
- Modify `MainActivity.kt` — header `PROF` chip, dialog hosting,
  session ownership (activity-scoped), frame-metrics listener wiring
  to the activity window while recording.
- Modify `AndroidManifest.xml` + add `res/xml/file_paths.xml` —
  `FileProvider` for sharing the exported JSON.

### Session lifecycle

1. Idle: no listener, no RTT recording.
2. Start: reset accumulators; register frame-metrics listener on the
   activity window; `client.recordRtt = true`; stamp session start
   (wall + elapsed), process CPU time, heap/PSS baseline.
3. Recording: UI polls computed snapshots ~500 ms; frame listener and
   PONG handler accumulate restricted to the session window.
4. Stop: unregister listener, `recordRtt = false`; compute final
   percentiles/totals; enable Export.
5. Export: build JSON, write `profiler-<yyyyMMdd-HHmmss>.json` to
   `getExternalFilesDir(null)`, expose via FileProvider share intent
   and clipboard copy of the JSON text.

### Metrics definitions

- Rendering: per-frame total durations from frame metrics; count,
  FPS = count / durationSec, p50/p95/p99 (nearest-rank), jank16 =
  count > 16.7 ms, jank33 = count > 33 ms. Also averages for
  measure/layout/draw durations when available (FRAME_STATS fields).
- Link: `packetsSent` delta over session, `pongsReceived` delta,
  RTT samples min/avg/max, jitter = mean absolute successive
  difference, plus bridge mode + server protocol/version at stop.
- CPU/memory: process CPU % = (utime+stime delta from `/proc/self/stat`
  or `Debug.threadCpuTimeNanos` main-thread delta — implementation
  uses `System.nanoTime` + `Process.getElapsedCpuTime()` delta over
  session wall time), heap used/free/max (`Runtime`), PSS
  (`Debug.getPss()`), available RAM (`ActivityManager.MemoryInfo`).
  Snapshots at start and stop; report both + deltas for heap/PSS.
- Context: `Build.MODEL/MANUFACTURER`, Android release + SDK,
  app versionName/versionCode (PackageManager), `Protocol.PROTOCOL_VERSION`,
  session start/end timestamps (ISO-8601 UTC), durationMs.

### JSON schema (reportVersion 1)

```json
{
  "reportVersion": 1,
  "generatedAt": "2026-12-20T16:40:00Z",
  "durationMs": 60000,
  "device": {
    "model": "...", "manufacturer": "...",
    "androidRelease": "...", "sdkInt": 36,
    "appVersionName": "1.0", "appVersionCode": 1,
    "protocolVersion": 2
  },
  "link": {
    "bridgeMode": "VJOY", "serverProto": 2, "serverVersion": "1.0",
    "packetsSent": 1200, "pongsReceived": 400,
    "rttMs": { "min": 1.2, "avg": 3.4, "max": 9.8, "jitter": 0.9, "samples": 400 }
  },
  "rendering": {
    "frames": 3600, "fps": 59.8,
    "frameMs": { "p50": 8.1, "p95": 12.4, "p99": 18.9 },
    "avgMs": { "measureLayout": 2.0, "draw": 3.1 },
    "jank16": 12, "jank33": 1
  },
  "cpuMemory": {
    "cpuPercent": 4.2,
    "heapUsedKbStart": 12000, "heapUsedKbEnd": 13500,
    "pssKbStart": 45000, "pssKbEnd": 47000,
    "availRamKb": 2000000
  }
}
```

### Network history

While recording, the session builds a timeline (ms offsets from session
start, capped at 500 events):

- **RTT samples**: `(elapsedMs, rttMs)` pairs from the client ring
  (ring entries become timestamped pairs; cap 600).
- **Events**: `session_start`, `session_stop`, `server_found`
  (ip + protocol + version, from discovery), `incompatible_on/off`,
  `link_up` / `link_lost` (sender linkOk transitions), `stream_on/off`
  (logged by the activity toggle), and `rtt_spike`.
- **Spike definition**: a new RTT sample greater than
  `max(60 ms, 2.5 x running median)` of samples so far.
- **Spike context** ("what was happening"): drive-control snapshot at
  detection time — angleDeg, throttle, brake, active button names,
  streaming/resumed flags, speedKmh, bridgeMode, cumulative
  packetsSent. Supplied to the session by an activity lambda so the
  profiler never reaches into UI state directly.

JSON adds a `networkHistory` section:

```json
"networkHistory": {
  "spikes": 2,
  "samples": [ { "tMs": 1234, "rttMs": 4.2 } ],
  "events": [
    { "tMs": 0, "type": "session_start", "detail": "" },
    { "tMs": 1523, "type": "server_found", "detail": "192.168.0.10 proto=2 v1.0" },
    { "tMs": 20010, "type": "rtt_spike", "detail": "rtt=84.0ms median=3.1ms",
      "context": { "angleDeg": 20.0, "throttle": 1.0, "brake": 0.0,
                   "buttons": ["hb"], "streaming": true, "resumed": true,
                   "speedKmh": 0, "bridgeMode": "VJOY", "packetsSent": 8123 } }
  ]
}
```

The dialog shows spike count/max RTT plus the latest events (type,
time, detail) above the export buttons.

### Error handling

- Frame-metrics listener requires API 26+ (minSdk 26 ✔ all frame
  stats available); missing fields degrade to total-duration-only.
- `Debug.getPss()` failures yield -1 fields, never crash the session.
- Export IO failures surface as an in-dialog error line; JSON text
  remains available via Copy.
- Starting a session while one is recording restarts it cleanly
  (listener re-registered once, accumulators reset).

### Testing / verification

1. Build release APK (existing `build_apk.ps1`); note: editing
   `MainActivity.kt` may need a `gradle clean` first (observed
   incremental-compile issue with the Compose compiler plugin).
2. Install on emulator-5554-class device; cold launch has no FATAL.
3. Open profiler, Start, interact ~15 s (drag wheel, tap buttons),
   Stop; live rows show non-zero frames/packets.
4. Export; pull the JSON from external files via adb; parse with
   PowerShell `ConvertFrom-Json`; assert schema keys and sane values
   (frames > 0, duration > 0, rtt samples >= 0).
5. Share intent resolves (FileProvider) without crash; Copy puts
   JSON text on the clipboard.
6. Network history: JSON contains `networkHistory` with session/stream
   events (spikes may be 0 on the emulator, which receives no PONGs;
   spike detection itself is verified on the physical phone).
