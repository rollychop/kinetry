# Motion replay: record the pose math, not the video

Status: design, ready for one implementer pass. Date: 2026-12-22. Base: `wip/rc2` at `0ab7570`.

Owner's ask: "Can we also only record math for workout. And user can view in math skeleton or something." / "No math means calculated video. We don't need to record full video it will also save storage as well."

So: during a camera coach set, save **only what the coach calculated** (landmark positions, the key angle, rep and cue events over time). Never a camera picture. Let the user play it back later as the animated skeleton, like a video. Keep it small. The same file doubles as a tuning corpus for rep thresholds, which the developer can get only when the user exports it themselves.

User-facing name: **Motion replay** (fits "Annotated Motion"; avoids the word "video", which would scare people and be untrue).

---

## 0. Key decisions (TL;DR)

| Question | Decision |
|---|---|
| Opt-in | Global setting **Settings → Camera coach → Save motion replays**, default **Off**. When on, the setup screen shows a chip `SAVING MOTION · NO VIDEO` that turns it off for this set only. |
| What is kept | 23 landmarks (nose + 11–32: shoulders to feet), x, y, visibility, presence. No z, no face points 1–10. Plus per frame: smoothed key angle, tracking/ready/framing bits, side. Plus events: rep / no-rep, shown cue changes, spoken cues, switch sides, camera change. |
| Rate | Decimated to ~15 fps (keep a frame when ≥ 60 ms since the last kept one); frames that carry an event are always kept. |
| Encoding | Coords `round(x * 10 000)` as ints, vis/presence `round(v * 100)`; per-chunk keyframe then zigzag-varint deltas, planar (all x, then all y, …); chunks of ~2 s, each deflated (`java.util.zip.Deflater`, level 6) and CRC-32 checked. |
| Size | **≈ 65–80 KB per minute** (simulated, see §5). A typical 1-min set ≈ 70 KB; a 30-min cap ≈ 2.3 MB. Under the 100 KB/min target. |
| Where | A file per set: `noBackupFilesDir/recordings/<uuid>.krec`, linked from `camera_result.recordingId` (new nullable column, DB v1 → v2). Not a Room blob. |
| Backup / export | **Excluded** from Android backup and device transfer (it lives in `no_backup/`) and from the JSON/CSV log export. Exported only one at a time by the user (Save to files via SAF; Share via share sheet in phase 3). |
| Cleanup | Deleted with its set, by Delete all data, by Settings → Data → Delete motion replays, and by a sweep (orphans, `.part` files > 24 h). Auto-prune oldest when total > 50 MB. Per-set cap 30 min. |
| Replay | Full-screen dark screen, same `SkeletonOverlay` on a ruled graphite grid, auto-framed to the body; scrubber with rep and cue markers, play/pause, 0.5×/1×/2×, previous/next rep, angle pill, rep count and cue card as they were at that moment. Opens from the camera summary, session detail and the exercise History tab. |
| Privacy | No images, ever; on-device; opt-in; not backed up; privacy policy gains a "Motion replays" section. Data safety: still nothing collected. |
| Threading | Encode on the coach executor into a reusable buffer (microseconds, no I/O); deflate + write on a separate single-thread `kinetry-rec-io` executor; bounded queue; if the disk falls behind, the replay is marked truncated, the coach never waits. |
| Crash safety | Write to `<uuid>.krec.part`; each chunk is self-contained (keyframe + CRC), so a killed app leaves a readable prefix. Renamed to `.krec` on Save, deleted on Discard. |
| Tuning | Every replay can be re-run through `CoachSession` in a JVM test (that's why presence and the 23 points are kept). Per-replay "Save tuning data" writes CSV (angles per frame + events) or the raw `.krec`. |

---

## 1. User flow

### 1.1 Turning it on
- **Settings → Camera coach** gets a switch row: **Save motion replays** — subtitle "Keep the skeleton and angles of each set to watch later. No video is saved."
- The first time it's switched on, a bottom sheet (`KtSheet`) explains, then the switch flips:
  - Title: "Motion replays"
  - Body: "Kinetry saves only the points and angles the coach works out — never a camera picture. About 70 KB a minute. Replays stay on this phone: they aren't in Android backup or in your exported log. Delete them any time in Settings → Data."
  - Buttons: **Turn on** (accent) · **Not now** (ghost).
  - DataStore key `camera_replays` (Boolean, default false) and `camera_replays_explained` (Boolean).
- **Per-set override:** when the setting is on, the setup chrome (next to the existing `VIDEO STAYS ON THIS PHONE` chip) shows a toggle chip `SAVING MOTION · NO VIDEO` with a small record-dot glyph (hollow ring, not red: red reads as "recording video"). Tap → `MOTION NOT SAVED` for this set only. 48dp target, `Role.Switch`, stateDescription "On"/"Off". Hidden when the setting is off (no nagging prompt in the coach).

### 1.2 During the set
- Recording starts at the `Started` event (phase LIVE) and stops at End. Setup and countdown frames are not recorded.
- Nothing else changes on screen. No red dot, no timer: the chip in setup was the consent.

### 1.3 Camera summary sheet
- When a replay exists, a row appears under the rep chart, above "Most frequent cue":
  `MOTION REPLAY · 0:58 · 64 KB` annotation, then a ghost button **Watch replay** (play-triangle vector, 56dp).
- **Save to log / Add to this workout** keeps the replay with the set. **Discard** deletes it. Confirm-discard copy adds "…and its motion replay" when there is one.

### 1.4 Where replays live afterwards
- **Session detail:** each camera set row gets a trailing 48dp play icon button, contentDescription "Watch motion replay, set 2, squat". Only when the file exists.
- **Exercise detail → History tab:** rows for camera sets with a replay show the same play button.
- **Settings → Data:** new row **Motion replays** — subtitle `14 replays · 1.2 MB` (or "None saved") — and in it **Delete all motion replays** (danger, confirm sheet: "Delete 14 motion replays? Your sets and counts stay in the log."). Delete all data also deletes every replay.
- From the replay screen overflow: **Save tuning data…**, **Delete replay** (set stays).

---

## 2. Replay screen (`ui/replay/ReplayScreen.kt`, route `replay/{recordingId}`)

Layout (portrait; landscape puts the controls in the right rail like the coach):

```
┌──────────────────────────────────────┐
│ ←  Squat · Dec 22                ⋮  │  top bar on scrim (48dp icons)
│              7 / 10                  │  numeralXL white with halo, as at the playhead
│                                      │
│        (skeleton on graphite         │
│         ruled 16dp grid)   KNEE 92°  │  same overlay + angle pill
│                                      │
│  ┌ Go a bit lower ────────────────┐  │  cue card as it was at that time
│  └────────────────────────────────┘  │
│  0:23 ━━━━━━━●━━━━━━━━━━━━━━ 0:58    │  scrubber
│       ▮ ▮ ◇▮ ▮ ▯◆ ▮ ▮                │  rep / no-rep / cue markers
│  [|◁ rep]   [ ▶ ]   [rep ▷|]  0.5× 1× 2× │
└──────────────────────────────────────┘
```

- **Chrome:** always dark (camera chrome, B2). Background `CameraChrome` black/graphite with the B6 16dp ruled grid in `hairline` at low alpha, so it reads as a diagram, not a camera.
- **Skeleton:** reuse `SkeletonOverlay` unchanged in look. Two small API additions:
  1. `fit: NormalizedRect? = null` — when set, the overlay maps that region of the image to *fit* (letterbox) the view instead of FILL_CENTER cover. Implement as a `ViewMapper` option (`cover: Boolean = true`; with `cover = false` the scale is `min` of the two ratios, and an optional crop rect offsets it). Existing callers unchanged.
  2. Nothing else: the replay builds a `CoachFeed` per displayed frame (phase LIVE, `pose`, `state`, `marks`), so dashed-when-not-tracking, the key-angle arc, the pill and the flagged-joint ring/diamond all behave exactly as live.
- **Auto-frame:** `fit` = union bounding box of all landmarks with visibility ≥ 0.5 over the whole recording, padded 12% (min height 0.4), in pixel aspect. The figure fills the screen even if the user stood small in frame. Fixed for the whole replay (no zoom pumping).
- **Mirroring:** follow the recorded camera (`front` per CAMERA record) and the user's Mirror preview setting, so the replay looks like what they saw.
- **Rep count / cue card / angle pill:** derived from events at the playhead (count = counted reps with `endMs ≤ t`; cue = last CUE record ≤ t). Same components as `CoachScreen` (extract `RepCount` and `CueCard` composables if they're private).
- **Marks:** `CoachJoints.keyTriple / flagged / cueAngle` need the `CameraSpec`; look it up by `exerciseId` from the header (content repository). If the exercise is gone, draw the skeleton without marks.
- **Smoothness:** draw-time linear interpolation between the two frames around the playhead when the gap ≤ 150 ms and both points are visible ≥ 0.25; otherwise hold the earlier frame. 15 fps data then looks fluid at 60 Hz.
- **Controls** (all 56dp, contentDescriptions, ≥ 8dp apart):
  - Play/Pause (toggles; at the end, Play restarts from 0). No looping.
  - Speed: segmented `0.5× · 1× · 2×` (mono labels, `Role.RadioButton`).
  - Previous rep / Next rep: jump to the attempt's `startMs` (counted and no-reps both). Disabled at the ends.
  - Elapsed `0:23 / 0:58`, JetBrains Mono, `tnum`.
- **Scrubber:** custom `Slider`-like track. Drag pauses and resumes on release if it was playing. Markers drawn under the track, never colour alone (B9):
  - counted rep: solid vermilion 2×10dp bar at the rep's bottom time (time of `min` — store it, see REP record) ;
  - no-rep: hollow bar with hatch + `NO REP` on long-press tooltip;
  - fault cue start: small ink diamond (the same diamond as the cue card marker); INFO cues not marked.
  - Tapping a marker seeks to it.
- **Rep list** (below the controls on tall screens, a sheet behind a "Reps" button otherwise; always used at large text ≥ 1.6× instead of the marker strip): `REP 3 · KNEE 92° LOW · COUNTED` rows, tap to jump. Mirrors `RepTable` in the summary.
- **Reduced motion** (B7): no autoplay on open (opens paused at the first rep's lowest frame, so the still frame is meaningful); no interpolation tween when jumping (instant); playback itself still works when the user presses Play (it is user-started content, like a video), but the rep-bump animation on the count is replaced by an instant change.
- **Default (motion on):** opens and autoplays once at 1× from 0.
- **TalkBack:**
  - Canvas stays decorative (`clearAndSetSemantics {}`), as in the coach.
  - A heading text (visually the top bar title) plus an invisible-to-sight summary node first in traversal: "Motion replay of squat, 58 seconds. 8 reps counted, 2 not counted, 1 too shallow, 1 too fast. Most frequent cue: Go a bit lower." (strings in English + Hindi).
  - Scrubber: `progressSemantics` with `stateDescription` "0:23 of 0:58, rep 4" and custom actions "Next rep", "Previous rep".
  - On a rep jump, a polite announcement: "Rep 4, knee 88 degrees, counted." No announcements during playback (would spam).
- **Errors:** missing file → this screen is never offered (buttons hidden); corrupt/partial file → plays what was readable, with an annotation `PARTIAL REPLAY` in the top bar; newer format → empty state "This replay was made by a newer version of Kinetry."

---

## 3. Data format: `.krec` v1

All integers little-endian. "varint" = unsigned LEB128; "zz" = zigzag-encoded signed varint.

### 3.1 File layout

```
magic      4 bytes  "KREC"
version    u8       1
flags      u8       0 (reserved)
headerLen  u16
header     headerLen bytes, UTF-8 JSON (uncompressed, human readable)
chunk*     repeated:
  len      u32      deflated payload length
  crc      u32      CRC-32 of the deflated payload
  payload  len bytes, raw-deflate of the chunk body
```

- No footer index: the reader scans chunks. An END record inside the last chunk marks a complete file. Missing END = partial.
- Chunk target: 30 kept frames or 2 000 ms, whichever first. Each chunk body **starts with a keyframe** (absolute values) so any chunk decodes alone: this gives crash recovery, CRC isolation and O(chunks) seeking.

### 3.2 Header JSON (`RecordingHeader`, `@Serializable`, `ignoreUnknownKeys`)

```json
{
  "app": "kinetry", "format": 1, "appVersionCode": 64,
  "id": "6f0c…uuid", "exerciseId": "squat", "coachId": "squat",
  "kind": "REPS", "view": "SIDE", "variant": null, "keyLabel": "KNEE",
  "holdSide": "AUTO",
  "startedAt": 1766400000000,
  "image": { "w": 480, "h": 640 }, "front": true,
  "landmarks": [0,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25,26,27,28,29,30,31,32],
  "coordScale": 10000, "probScale": 100, "targetFps": 15,
  "thresholds": { … CoachThresholds as JSON … }
}
```

- `thresholds`: make `CoachThresholds` (and its nested data classes) `@Serializable` so each replay records the thresholds it was judged with. This is what makes before/after tuning comparisons honest.
- Header holds no personal data beyond what the set row already has (no name, no device id).

### 3.3 Chunk body: records

Every record = `tag u8, bodyLen varint, body`. Unknown tags are skipped by length (forward compatible within v1).

| Tag | Record | Body |
|---|---|---|
| 0x01 | FRAME | `t` varint (for the chunk's first frame: ms since the first recorded frame; otherwise ms since the previous FRAME), `bits` u8, `key` varint (0 = none, else `round(angle*10)+1`), then if `bits.hasPose`: 4 planes × 23 values (x, y, vis, pres) as zz — absolute for the chunk's first frame, delta vs the previous FRAME otherwise |
| 0x02 | REP | `t` varint (ms from start, absolute), `index` varint (attempt index from 1, = `RepTrace.index`), `counted` u8, `reason` u8 (NoRepReason ordinal + 1, 0 = none), `startMs`, `endMs`, `bottomMs` varints (abs), `min`, `max` zz (tenths of a degree), `side` u8 (0 none, 1 L, 2 R) |
| 0x03 | CUE | `t` varint (abs), `spoken` u8, `keyLen` u8, `key` UTF-8 (`cue.go_lower`, `pose.tree_pose.right_knee.low`; empty = no cue). Written when the shown cue key changes, or a cue is spoken. |
| 0x04 | SWITCH_SIDES | `t` varint |
| 0x05 | CAMERA | `t`, `w`, `h` varints, `front` u8 — written at start and when the camera flips or the analysis size changes |
| 0x06 | TRUNCATED | `t`, `reason` u8 (1 = disk behind, 2 = 30-min cap, 3 = write error) — after this no FRAMEs follow |
| 0x7F | END | `frames` varint, `durationMs` varint, `reps` varint, `noReps` varint |

`bits` (FRAME): bit0 hasPose, bit1 tracking, bit2 ready, bit3 framingOk, bits4–5 side (0 none, 1 L, 2 R), bits6–7 workingSide.

- Landmarks are **raw, unmirrored, unsmoothed** MediaPipe values (as the coach got them), clamped to [-1, 2] before quantising. The smoothed key angle is stored separately because the One Euro state can't be rebuilt from a decimated stream exactly.
- Other joint angles are **not stored**: they're recomputed from the landmarks by `JointAngleExtractor` when needed (export, tuning). That keeps the file small and always uses the current angle maths.
- Decoding fills the 10 face points (1–10) with the nose position at visibility 0 / presence 0, so the result is a valid 33-point `PoseFrame` that every existing API accepts. Nothing reads face points except the nose (checked: `RepCoaches.kt:71` uses NOSE; `FramingCheck` reads presence; no code reads z).
- `bottomMs` on REP: the frame time of the key angle's min (max for push-up lockout-style coaches if needed); add it to `RepEvent`/`RepTrace` cheaply, or compute in the recorder as the time of the extreme key angle inside `[startMs, endMs]` from frames it saw. Recorder-side is simpler: no core API change.

### 3.4 Precision

- Coords step 1e-4 of the image = 0.064 px at 640 px. Angle error from quantisation for a 100 px limb ≈ 0.04°. Visibility/presence step 0.01 — finer than any gate (0.25 / 0.5 / 0.6).

---

## 4. Code layout

### `:core` (pure Kotlin, JVM tests) — new package `app.klabs.kinetry.core.replay`
- `RecordingHeader` (serializable).
- `ReplayEncoder` — `start(header)`, `frame(frame: PoseFrame, state: CoachState): Boolean` (returns whether kept), `event(...)` helpers driven by `CoachState`, `takeChunkIfReady(): ByteArray?`, `finish(summary): ByteArray`. Owns decimation, keyframe/delta state (`IntArray` prev planes, no per-frame allocation besides the growable buffer), chunk cut. No I/O, no deflate (so it's trivially testable and thread-confined).
- `ChunkCodec` — `deflate(body): ByteArray` / `inflate(...)` with `Deflater(6, nowrap=true)` / `Inflater(true)`, CRC32.
- `ReplayReader` — `read(input: InputStream, maxBytes = 16 MB): ReplayReadResult` → `Ok(Replay)` / `NotAReplay` / `NewerFormat(v)` / `Empty`. `Replay(header, frames: List<ReplayFrame>, events: List<ReplayEvent>, complete: Boolean, truncatedReason)`. `ReplayFrame(t, poseFrame?, bits, keyAngle?)`. Bad-CRC or undecodable chunks are skipped; the rest still read.
- `ReplayTimeline` — pure playback maths: `indexAt(t)`, `interpolated(t)`, `repCountAt(t)`, `cueAt(t)`, `markers()`, `nextRep(t)` / `prevRep(t)`, `autoFrame(): NormalizedRect`.
- `TuningExport` — `csv(replay, extractor): String` and `json(replay): String` (§9).

### `:app`
- `camera/ReplayRecorder` — wraps `ReplayEncoder` on the coach executor; owns `kinetry-rec-io` single-thread executor and the `.part` file. API: `start(header)`, `onFrame(frame, state)`, `onSwitchSides(t)`, `onCamera(...)`, `finish(summary, done: (RecordingInfo?) -> Unit)`, `abort()`.
- `CoachPipeline` gets an optional `recorder: ReplayRecorder? = null` constructor param; in `process()` LIVE branch, after `session.update(frame)`: `recorder?.onFrame(frame, s)`; on `Started`: `recorder?.start(...)`; `finishEnd`: `recorder?.finish(summary)` before `done(...)`. Null = today's behaviour exactly (all existing pipeline tests untouched).
- `data/ReplayStore` — dir `noBackupFilesDir/recordings/`; `partFile(id)`, `commit(id)` (rename `.part` → `.krec`), `delete(id)`, `exists(id)`, `usage(): Pair<count, bytes>`, `deleteAll()`, `sweep(referenced: Set<String>)`, `prune(capBytes = 50 MB, keep = setOf(currentId))`.
- `data/db`: `CameraResultEntity.recordingId: String? = null`; `KinetryDatabase.VERSION = 2`; `MIGRATION_1_2 = ALTER TABLE camera_result ADD COLUMN recordingId TEXT`; export `app/schemas/.../2.json`; DAO: `recordingIds(): List<String>`, `recordingIdsForSession(sessionId)`.
- `core.log.CameraSet` gains `recordingId: String? = null` (so it rides the player hand-back JSON and `SummaryCodec`/`CameraSetCodec` saved state with no other change). `TrainingRepository` writes it into `CameraResultEntity`. `CameraResultData` (export) does **not** get it.
- `ui/replay/ReplayScreen`, `ReplayViewModel` (reads on `Dispatchers.IO`, holds `Replay` + `ReplayTimeline`; playhead driven by `withFrameNanos` in the composable).
- Settings: `SettingsStore` keys `camera_replays`, `camera_replays_explained`; Camera section switch; Data section row.

---

## 5. Size estimates

Python simulation (`/tmp/recsim/sim*.py`, synthetic squats every 2.5 s, Gaussian landmark jitter σ = 0.003 of the frame, realistic near/far-side visibility), 60 s:

| Option | KB / min |
|---|---|
| A. Raw floats, 33 points × (x,y,z,vis,pres), 30 fps | 1 174 |
| B. Floats x,y,vis, 23 points, 15 fps | 250 |
| C. u16 x,y + u8 vis, 23 points, 15 fps, no delta | 105 (99 deflated) |
| D. C + delta zigzag varint | 93 (78 deflated) |
| D, all 33 points, deflated | 112 |
| D, 23 points at 30 fps, deflated | 153 |
| **Chosen: ×10 000 ints, vis+presence ×100, planar delta varint, deflate, 23 pts, 15 fps** | **66 (σ 0.002) · 70 (σ 0.003) · 77 (σ 0.006)** |

Events add < 1 KB/min. Chunk framing ≈ 8 B per 2 s.

- 1-min set ≈ 70 KB. 30-min cap ≈ 2.3 MB.
- Heavy user, 3 camera sets a day × 300 days ≈ 1 000 min ≈ 70 MB a year → hence the 50 MB auto-prune (oldest first; about 12 hours of replays).
- The real MediaPipe jitter on a phone must be measured (add to `docs/real-phone-tests.md`); budget test fails CI above 100 KB/min on the synthetic set.

---

## 6. Storage, cleanup, backup, export

- **File, not Room blob:** 2 MB replays would hit the 2 MB CursorWindow limit, bloat `kinetry.db` (which *is* backed up) and slow export. Files stream and delete cheaply.
- **Location:** `context.noBackupFilesDir/recordings/` — excluded from Auto Backup and device transfer by Android itself, matching how the workout draft is kept (`DraftStore`). No change to `backup_rules.xml`/`data_extraction_rules.xml` needed; add a comment there saying replays live in `no_backup/` on purpose.
- **Lifecycle:**
  1. Start: `<id>.krec.part` created on the IO executor.
  2. End: END record, `fd.sync()`, still `.part`. `recordingId` kept in the VM and `SavedStateHandle` (with the summary) so process death with the summary up keeps it.
  3. Save (standalone) → `commit(id)` then insert set + camera_result with `recordingId`. If insert fails, delete the file.
     Save (from player) → `commit(id)`, `CameraSet.recordingId` goes back to the player; it's referenced from the draft until the workout is finished.
  4. Discard / back out → `delete(id)`.
- **Deletes:** `TrainingRepository` delete paths (session, set, deleteAll) collect `recordingId`s before deleting rows and delete the files after the transaction. `LogTransfer.deleteAll` also calls `ReplayStore.deleteAll()`.
- **Sweep** (app start, after DB open, on `AppScope` IO; and when Settings → Data opens): delete `.part` files older than 24 h; delete `.krec` files whose id is in neither `camera_result.recordingId` nor the current draft (regex `"recordingId":"([0-9a-f-]{36})"` over the draft file), and older than 1 h (guards a save in progress). Rows whose file is missing (e.g. restored from backup on a new phone) just show no replay button.
- **Prune:** after each commit, if total > 50 MB, delete oldest committed replays (by mtime) until under, never the one just saved; clear their `recordingId` (set NULL).
- **JSON/CSV log export & import:** unchanged; replays and `recordingId` are not exported (`CameraResultData` has no field; export schema stays 1). Import never creates replays.
- **Settings → Data:** "Motion replays · 14 · 1.2 MB" (from `ReplayStore.usage()`, `Formatter.formatShortFileSize`), Delete all motion replays with confirm.

---

## 7. Privacy

- No images, thumbnails or frames are ever written; the recorder only sees `PoseFrame` + `CoachState` (enforced by API: `ReplayRecorder` has no bitmap/ImageProxy parameter; a test asserts the encoder's inputs).
- Opt-in, default off; per-set off switch; on-device; not backed up; not in the exported log; leaves the phone only when the user taps Save tuning data / Share and picks the destination.
- Still no INTERNET permission.
- **privacy-policy.md** — new section after "The camera form coach":
  > **Motion replays (off unless you turn them on).** If you turn on Settings → Camera coach → Save motion replays, Kinetry keeps, for each camera set, the positions of 23 body points and the angles, rep counts and cues the coach worked out, so you can watch the set again as a moving skeleton. No camera picture or video is ever saved. Replays stay on your phone, are not included in Android backup or in the exported log, and are deleted with their set, with Delete all data, or in Settings → Data. A replay leaves your phone only if you save or share it yourself.
  - Keep "Camera frames are never saved, recorded or sent anywhere." (still true).
  - Under "What's stored on your phone", add "motion replays (if turned on)".
- **data-safety.md:** add a line under on-device processing: motion replays are on-device only, excluded from backup; no change to the form answers (nothing collected/shared by the developer). User-initiated sharing to a destination they choose is not developer collection.
- In-app: the setup chip and the explainer sheet are the disclosure; Settings → About privacy line gains "Motion replays, if you turn them on, keep body points, not pictures." Hindi strings for all new text.
- The tuning export sheet warns: "This file holds your movement data (body points and angles, no pictures). Share it only with people you trust."

---

## 8. Threading and performance

- The coach executor (`kinetry-coach`) is also CameraX's analysis thread, so the recorder must add ≈ 0 latency there:
  - `onFrame` does decimation check, quantisation and varint writes into a reusable growable `ByteArray` (≈ 100 bytes per kept frame; ~5 µs).
  - When a chunk is cut, its bytes are copied (~2 KB) and posted to `kinetry-rec-io` (single thread, `Thread.MIN_PRIORITY`), which deflates (reused `Deflater`), CRCs and appends to the `.part` file via a `BufferedOutputStream` + `flush()` per chunk (no fsync per chunk; one `sync()` at finish).
  - Queue bound: ≤ 8 pending chunks (~16 s). If exceeded, the recorder writes TRUNCATED(1) and stops recording; coaching continues. Same for any `IOException` (TRUNCATED(3)) and the 30-min cap (TRUNCATED(2)).
  - Low storage: before start, if `usableSpace < 20 MB`, don't record for this set (chip shows `MOTION NOT SAVED · LOW STORAGE`).
- `finish()` posts END and sync to the IO executor and calls back on the coach executor; `finishEnd` must not wait on it for the summary to show — the summary shows at once; the Watch replay row appears when the callback lands (normally < 50 ms).
- Replay screen: decode on IO (a 1-min file decodes in a few ms; 30-min ≈ 27 000 frames ≈ 2.5 M ints, fine), frames held as compact `FloatArray`s per plane rather than 27 000 `PoseFrame`s; build the `PoseFrame` for the displayed frame only.

---

## 9. Tuning export

From the replay screen overflow → **Save tuning data…** → sheet with the privacy warning and three choices, each through SAF `CreateDocument` (same pattern as `DataSettings`):

1. **Angles (CSV)** — `kinetry-squat-2026-12-22-1430.csv`. One row per kept frame:
   `t_ms,has_pose,tracking,ready,framing_ok,side,key_angle,left_knee,right_knee,left_hip,right_hip,left_elbow,right_elbow,left_shoulder,right_shoulder,torso_lean,rep_event,cue`
   Angles recomputed with `JointAngleExtractor` (one decimal, empty when not visible). `rep_event` is `rep:3`, `norep:DEPTH`, or empty; `cue` the cue key when it changed. First lines are `#`-comments with the header JSON (exercise, view, app version, thresholds).
2. **Angles + events (JSON)** — `{ "format":"kinetry-tuning", "version":1, "header":{…}, "frames":[{ "t":0,"bits":…,"key":92.4,"angles":{…} }], "events":[…] }`.
3. **Raw replay (.krec)** — the file as is: the input for the JVM re-run harness below.

**Phase 3:** **Share…** via `ACTION_SEND` + `FileProvider` (new `<provider>` exposing only `cache/share/`; the file is copied there on tap and the folder emptied at next app start). Optional: SAF covers the need first.

**Developer harness** (`core/src/test/.../replay/RecordedSetsTest.kt`): reads every `core/src/test/resources/recordings/*.krec` with a sidecar `*.expected.json` (`{"reps":8,"noReps":2}` labelled by a human watching the replay), feeds the decoded frames through `Coaches.session(spec)` with the current thresholds, and asserts the counts. Real-phone recordings from the owner become the regression corpus for the squat / split-squat fixes in `docs/TODO.md`.

---

## 10. Tests to write

`:core` (JVM):
1. **Round-trip precision:** random 33-point frames → encode → decode: |Δx|,|Δy| ≤ 5e-5, |Δvis|,|Δpres| ≤ 0.005; key angle within 0.05°; bits exact; face points filled at visibility 0; values outside [-1, 2] clamp.
2. **Angles survive:** `JointAngleExtractor` on decoded vs original frames, every joint within 0.1° at 640×480.
3. **Coach re-run equality:** synthetic squat / push-up / plank sessions from the existing synthetic generators → record through `CoachSession` → decode → re-run → same reps, no-reps and reasons (hold seconds within 0.2 s).
4. **Decimation:** 30 fps input → 14–16 fps kept; frames with REP/CUE events always kept; stale/duplicate timestamps (`FrameTime.isStale`) never written.
5. **Size budget:** the 60 s synthetic squat (σ 0.003) ≤ 100 KB; 10 s all-empty frames (no person) ≤ 2 KB.
6. **Chunking:** each chunk decodes alone; chunk count for 60 s = 30 ± 1.
7. **Corrupt files:** truncated mid-chunk → earlier chunks read, `complete = false`; flipped byte in chunk 3 → chunks 1, 2, 4… read; wrong magic → `NotAReplay`; version 2 → `NewerFormat`; zero bytes → `Empty`; header length beyond file → `NotAReplay`; unknown record tag skipped; > 16 MB refused.
8. **Timeline:** `indexAt` binary search at boundaries; `repCountAt` before/at/after a rep end; `cueAt`; next/prev rep at ends; speed 0.5/1/2 maps 1 000 ms wall time to 500/1 000/2 000 ms playhead; interpolation off across a > 150 ms gap; `autoFrame` covers all visible points with padding.
9. **TuningExport:** CSV header exact, row count = frames, empty cells for invisible joints, comment lines parse back as the header JSON.

`:app` (Robolectric / instrumented as the repo already does):
10. **Recorder never blocks:** IO executor held by a latch; 2 000 frames offered on the coach thread complete in < 200 ms total; file ends with TRUNCATED(1); coaching results identical to no recorder.
11. **Crash safety:** kill after N chunks (abandon recorder without finish) → `.part` readable with N chunks; sweep deletes it after 24 h (fake clock), keeps it before.
12. **Lifecycle:** Save commits and links `recordingId`; Discard deletes; player hand-back carries `recordingId` through `CameraSetCodec`; process death with summary up keeps it.
13. **DB migration 1 → 2** in `DbMigrationTest`; schema 2.json committed.
14. **Sweep / prune / delete:** orphan removed, draft-referenced kept, delete session removes its files, Delete all data removes the folder, prune keeps the newest and nulls the ids it removed.
15. **Backup exclusion:** files are under `noBackupFilesDir` (assert path), and backup XMLs don't include it.
16. **Export unchanged:** JSON export of a log with replays has no `recordingId` and schema 1.
17. **Screenshot tests** (existing Paparazzi/Roborazzi setup): replay screen portrait/landscape, 1.6× text (rep list instead of markers), reduced motion paused state, partial-replay annotation, Settings Data row, summary sheet with the Watch replay row, setup chip on/off.
18. **Semantics test:** summary node text, scrubber stateDescription and custom actions, play-button contentDescriptions.

---

## 11. Phased plan (one implementer pass, three commits)

### Phase 1 — Format and recording (core + pipeline + storage)
- `core.replay`: `RecordingHeader`, `ReplayEncoder`, `ChunkCodec`, `ReplayReader`; `CoachThresholds` serializable.
- `ReplayRecorder`, `ReplayStore`, `CoachPipeline` hook, DB v2 + migration, `CameraSet.recordingId`, repository writes/deletes, sweep + prune, settings keys + Camera switch + explainer sheet + setup chip.
- Tests 1–7, 10–16.
- **Accept when:** with the setting on, a squat set saved from Today produces `no_backup/recordings/<id>.krec` ≤ 100 KB/min, linked in `camera_result`; discard leaves no file; setting off creates nothing; coach frame timing unchanged (FrameStats fps within 1 fps of a run without recorder on the CI emulator); all existing tests pass.

### Phase 2 — Replay UI
- `ReplayTimeline`, `ViewMapper` fit option, `SkeletonOverlay` `fit` param, `ReplayScreen` + VM + route, entry points (summary sheet, session detail, exercise History), Settings → Data usage row + delete all, per-replay delete.
- Tests 8, 17, 18.
- **Accept when:** replay plays at 0.5/1/2×, scrubbing and rep jumps land on the right count and cue, markers match the summary's rep chart, TalkBack reads the summary and scrubber state, reduced motion opens paused with no tweening, UI critic passes B9/B10 on the new screens (dark chrome, 56dp controls, no colour-only markers), README screenshots updated.

### Phase 3 — Tuning export and docs
- `TuningExport` (CSV, JSON) + SAF save of CSV/JSON/raw; optional Share via `FileProvider` on `cache/share/`; `RecordedSetsTest` harness with one synthetic fixture.
- Docs: privacy-policy.md section, data-safety.md line, design.md B8 "Motion replay" entry, plan.md feature line, real-phone-tests.md items (measure real KB/min and jitter; replay on a 2 GB phone; 30-min set), TODO.md entries.
- Tests 9.
- **Accept when:** an exported CSV opens in a spreadsheet with one row per frame and matching rep events; a `.krec` from a real phone dropped into `test/resources/recordings` with an expected file runs in CI; privacy texts updated in English and Hindi.

---

## 12. Open points for the owner (none block phase 1)
- Default off is assumed (privacy-first). If he wants it on by default for himself, the setting does that in one tap.
- 50 MB cap and 30-min per-set cap are guesses; tune after a week of real use.
- Share sheet (phase 3) adds a `FileProvider`; SAF alone avoids any new manifest component.
