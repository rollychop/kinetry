# 3D packs: moves as data, automatic downloads, logo on the clothes — design and build plan

Planner, 2026-12-30. Base: origin/main = release-18 (8d432408); in flight: M4 muscles (`wip/3d-muscles`, fix round),
gait accuracy (`wip/3d-m3-gait`, recheck). Rohit's asks, his words:
1. "Why only 17 3d is this taking time? Can we make dynamic so app update is not needed?"
2. "Make auto download this files. 3d and exercises. Maybe one hash file if hash changes download the asset." / "Make wifi only off by default"
3. "Add the logo"

Short answer to (1) for the report: every 3D move today is Kotlin code (`core/human3d/*Clips.kt` + the solvers in
`Motion3d`, `SplitClip`, `PlankClip`, `GaitMove`), hand-tuned and run through the full review loop, and it ships inside
the APK, so every new move needs an app update and eats the 3 MB size cap (~0.18 MB left after M4). This plan turns
moves into downloadable data, so new moves need no app update and cost 0 APK bytes.

---

## 1. What exists today (read from main)

| Piece | Where | Today |
|---|---|---|
| Body packs (zip: LODs, textures, eyes/hair) | releases `human3d-v5`, pins in `tools/human3d/human3d-manifest.json`, copied into the APK at build | Download on tap (`Human3dPacks.download` → `Human3dWorker` → `PackDownloader`), Wi-Fi only ON by default, SHA-256 of zip + every inner file checked against the APK's pins on install and on every load |
| Studio light probe | same manifest | downloaded with the first body |
| Muscles pack (M4, not merged) | release `muscles3d-v2` (F 0.98 MB, M 0.98 MB, CC BY-SA) | on tap only, Wi-Fi only respected |
| 17 moves | Kotlin code in `:core` (`Moves3d.BY_ID`, `SquatClips.BY_ARCHETYPE`) + `core/src/main/resources/human3d/gait-{walk,jog}.json` (21 KB each) | in the APK |
| Exercise → move map, captions ("Shown in place, as on a treadmill."), credits (Bath CC BY), muscle tags (`MuscleMap.kt`, M4) | Kotlin + strings.xml EN/HI | in the APK |
| Dumbbell / goblet bell mesh | `render3d/PropMesh.kt` (procedural) | in the APK |
| Network | `:core:net`: `SafeHttp` (GET only), `AllowedHosts` = github.com, objects.githubusercontent.com, release-assets.githubusercontent.com; NSC dead-CA; process URL guard | unchanged by this plan |
| Food data | `DataManifest.pinned` (pins in the APK, no signing key) | unchanged (stays on tap) |
| Settings | `Human3dSettings.wifiOnly = p[WIFI] ?: true`; **`update()` writes every key on every save** | see §6.3: a stored `true` does not prove the user chose it |

The trust model so far is "pins in the APK": safe in a public repo with no key, but by construction new data needs an
app update. An updatable index needs its own integrity check (§3).

---

## 2. Design overview

```
github.com/rollychop/kinetry/releases/download/content-index/index.json   <- ONE signed file ("the hash file")
        | signature checked with the public key(s) in the APK, seq must not go back
        v
  index payload: every file the 3D view can use, with size + SHA-256 + format + tag
        |-- bodies  (human3d-vN zips + their inner pins; probe)
        |-- muscles (muscles3d-vN zips, bound to a body mesh hash)
        |-- props   (equipment meshes: dumbbell, bench, barbell, kettlebell, mat, block, wall, chair, bar, band/strap)
        |-- moves   (one small .kmove file per move per body, baked from the generator in CI)
        |-- exercises -> move map, archetype -> move map, captions EN/HI, credits, muscle tags
        v
  ContentSync worker: fetch index (throttled), diff hashes against what's on disk, download only changed files,
  verify SHA-256, atomic install, keep old file until the new one is verified, delete files no longer referenced.
```

Principles:
- **Data, never code.** Packs hold numbers, meshes, textures and plain text. Nothing in a pack is executed, evaluated,
  loaded as a class, used as a URL, or rendered as markup. A move file is joint-rotation splines + contact events + prop
  placements; the app has one fixed player. New motion *kinds* (lying, hanging, jumping, flows) are new *generator* code
  in CI, which bakes to the same data format, so they still need no app update.
- **Format versions.** Every index entry carries `format` (reader version) and `minApp` (versionCode). The app plays an
  entry only if `format ∈ SUPPORTED_FORMATS[kind]` and `minApp ≤ BuildConfig.VERSION_CODE`; otherwise it ignores the
  entry and the exercise keeps its drawing. The index may list the same move in several formats; the app takes the
  highest it supports, so older apps keep getting the older format. Unknown JSON fields are ignored; a breaking index
  change publishes `index-v2.json` and keeps `index.json` (schema 1) updated for old apps.
- **Offline never gets worse.** The APK carries a signed *bundled* index plus the 17 current moves baked as a bundled
  move pack (§7.3, P2). Downloaded content only replaces bundled content when it is verified and its format is supported.
  Once a body is installed, every move the index lists for it is downloaded in the same sync, so the 3D view never
  depends on the network after the first sync.
- **One worker, one hash file.** Body, probe, muscles, props and moves all go through one `ContentSync` unique work and
  the existing `PackDownloader` (resume, caps, SHA-256, atomic rename, `InstalledPacks`).

---

## 3. Integrity scheme (holds in a public repo)

### 3.1 Choice: ECDSA P-256 (ES256) signed index, platform crypto
- Index = JSON payload, wrapped in an envelope `{"v":1,"kid":"k1","alg":"ES256","payload":"<base64 of the exact payload bytes>","sig":"<base64 DER>"}`.
  The app verifies the signature over the payload bytes *before* parsing them (no canonical-JSON problems), with
  `java.security.Signature.getInstance("SHA256withECDSA")` and a public key (X.509 SPKI DER) compiled into the app.
- **Why not Ed25519:** minSdk is 28 and Android's platform `Signature` has no Ed25519 there (it arrives only in recent
  API levels), so we would ship our own Ed25519 code (~8-12 KB dex and hand-written crypto to review). ES256 is in every
  Android version, costs ~0 bytes, and is verified the same way in JVM tests. ECDSA's nonce risk is on the signing side
  only; signing uses OpenSSL in CI (system RNG). Signature malleability is irrelevant here (we never use the signature
  as an identifier).
- Verification happens at every process start on the stored envelope (cheap, ~1 ms) and on every fetched one; the
  bundled index in the APK is verified the same way (a CI build step fails if the bundled envelope does not verify).
- The payload lists **every** file by tag + name + size + SHA-256 (+ unpacked size/hash where gzipped, + inner pins for
  body/muscle zips as today). Every download is checked against it (`PackDownloader`, unchanged), and body/muscle zips
  are re-checked per inner file on load (as today). This is Rohit's "one hash file".

### 3.2 Keys: who holds what
- **Online key K1** (signs every index): generated once by the implementer with OpenSSL, stored straight into a GitHub
  Actions **environment secret** (`content-publish` environment, deployment branch `main` only) with `gh secret set
  --env`, then the local copy is shredded. Nobody can read a GitHub secret back, Rohit included. Public half committed in
  the app (`ContentKeys.kt`). Fork pull requests never receive secrets; no workflow uses `pull_request_target`.
- The signing job is separate from the build/test job: it receives only the finished payload bytes (as an artifact whose
  SHA-256 the test job printed), signs them with `openssl dgst -sha256 -sign`, and uploads. No Gradle, pip or Blender
  runs in the job that holds the key. Third-party actions in that job are pinned by commit SHA.
- **Recovery key K2 (owner decision D1, recommended):** a second key whose private half Rohit makes on his own laptop
  with one OpenSSL command and keeps in his password manager; he gives us only the public half. K2 never signs an index.
  It signs only a rare "key rotation" record (`rotation.json`: new K1 public key, revoked key ids, a rotation counter).
  The app trusts K1-signed indexes, plus any K1' that a valid K2-signed rotation names, and permanently drops revoked keys.
- **Does Rohit have to keep a key?** Without D1: **no**, he keeps nothing. With D1: he keeps one small file, used only
  if K1 leaks; losing it only means a leak falls back to "fix by app update".

### 3.3 If a key leaks or is lost (stated plainly)
- **To abuse a leaked K1 an attacker also needs write access to Rohit's repo releases**, because the app builds every
  URL itself: `https://github.com/rollychop/kinetry/releases/download/<tag>/<file>` with `tag` matching
  `content-index|content-files|human3d-v\d+|muscles3d-v\d+` and `file` a plain name; no URL is ever taken from the
  index. (Same as `GitHubVersionCheck` builds its release page from the tag.)
- **Worst case with both** (key + repo write, e.g. Rohit's GitHub account taken over): the attacker can push
  well-formed but wrong *data* — odd motions, a different body texture, misleading caption text — and make apps download
  up to the daily byte budget. They cannot run code (no code path from packs), cannot reach any non-GitHub host (network
  guard unchanged), cannot read anything from the phone (download only). Caption text is plain text with length and
  character checks; parsers have caps and fuzz tests.
- **Response:** with K2: publish a K2-signed rotation to a new K1 (and revoke the old one); apps switch at their next
  check, no app update. Without K2: ship an app update with a new K1 and the old key id on a deny list; until users
  update, their apps keep using the last good index they have (content keeps working, no new moves).
- **Lost K1** (secret deleted): same as a leak without urgency — rotate with K2, or ship the new key in the next app.
- Rohit's GitHub 2-factor sign-in protects all of this (owner item, not a decision).

### 3.4 Rollback and freeze attacks
- **Rollback:** the payload has a monotonic `seq`. The app stores the highest verified `seq` (noBackup folder) and
  refuses any index with a lower one; the bundled index's `seq` is the floor after a reinstall or data clear. Bad content
  is "rolled back" by publishing a *higher* seq that points at the older files.
- **Mix-and-match:** impossible: every file is bound by hash in one signed payload; a move also names the body rig hash
  it was baked for (`rig`), and a muscles pack the body mesh hash it binds to; the app pairs only matching hashes.
- **Freeze** (someone who controls the path keeps serving an old valid index): accepted risk. Impact: no new content;
  everything already installed keeps working. We do not add an expiry, because an expiry would make offline content stop
  working, which breaks the "offline must not get worse" rule.
- **Endless data:** index ≤ 512 KB; per-file caps by kind (move ≤ 64 KB, prop ≤ 512 KB, body/muscles ≤ 3 MB as today's
  2.5 MB cap + margin); automatic downloads ≤ 30 MB per 24 h; `PackDownloader.HARD_CAP` unchanged.
- **Beta channel:** debug builds read `index-beta.json`, release builds `index.json`. A batch is published to beta first,
  checked on CI goldens and (when he wants) on his phone, then promoted by a dispatch that re-signs the same payload with
  a higher stable `seq`.

### 3.5 Publish and asset hygiene
- Moves/props live as immutable, content-named assets (`<id>-<sha8>.kmove`) on release `content-files`; bodies and
  muscles keep their own `human3d-vN` / `muscles3d-vN` releases. The index is replaced last (`gh release upload
  --clobber`); a 404 during the swap is a normal "try later".
- GitHub allows 1,000 assets per release: a GC job deletes `content-files` assets not referenced by the last 5 stable +
  beta indexes and not by any shipped app's bundled index; CI warns at 800.
- **Never delete a release that a shipped app pins**: release-17/18 pin `human3d-v5` URLs directly. A CI check lists all
  bundled pins of every `release-N` and refuses deletion of those tags.

---

## 4. Index payload (schema 1)

```json
{
  "schema": 1, "seq": 7, "channel": "stable", "published": "2027-01-10T08:00:00Z", "repo": "rollychop/kinetry",
  "bodies":  [{"id": "f", "release": "human3d-v6", "format": 5, "rig": "<sha256 of skeleton block>",
               "mesh": "<sha256 of LOD meshes>", "zip": {"file": "gnm-f.zip", "size": 1370000, "sha256": "..."},
               "lods": [...], "textures": [...], "parts": {...}, "partTextures": {...}, "skinSrgb": [..]}],
  "probe":   {"release": "human3d-v5", "file": "...", "size": 0, "sha256": "..."},
  "muscles": [{"body": "f", "release": "muscles3d-v2", "format": 1, "bodyMesh": "<sha>", "zip": {...}, "pins": [...]}],
  "props":   [{"id": "dumbbell", "format": 1, "kind": "rigid", "file": "dumbbell-1a2b3c4d.kprop", "size": 0, "sha256": "..."}],
  "moves":   [{"id": "squat", "format": 1, "minApp": 200, "order": 1,
               "files": {"f": {"file": "squat-f-....kmove", "size": 2800, "sha256": "...", "rig": "<sha>"},
                         "m": {"file": "squat-m-....kmove", "size": 2750, "sha256": "...", "rig": "<sha>"}},
               "props": [], "caption": {"en": "...", "hi": "..."},
               "credit": null, "muscles": {"main": ["quads", "glutes"], "also": ["hamstrings", "core"]}}],
  "exercises":  {"squat": {"move": "squat"}, "diamond_push_up": {"move": "close_grip_push_up"}},
  "archetypes": {"squat": "squat", "squat_goblet": "goblet_squat", "squat_sumo": "sumo_squat", "chair": "chair_pose"},
  "credits":    [{"id": "bath-gait", "en": "...", "hi": "...", "licence": "CC-BY-4.0"}]
}
```
- Exercise ids unknown to this app's catalog are ignored. The catalog (202 exercises, cues, camera rules) stays in the
  app; making the catalog itself downloadable is out of scope here.
- Text checks (app + publish): NFC, ≤ 160 chars, no control or bidi-override characters, Latin/Devanagari/punctuation
  only, both languages present. Rendered as plain `Text`, never as links or HTML.
- Credits: a move's `credit` must show wherever it plays (as today for gait); Settings → Licences lists credits from the
  installed index plus the bundled ones.

---

## 5. Move file format `.kmove` v1 (baked, per body)

- Header: magic `KMOV`, format 1, body rig hash (32 B), period (s), still time, loop flag, bounds (cylinder r, h for
  auto-framing), `staticBalance`, `maxAccel` (for the tests), keyTimes (tests and the seek bar).
- Tracks: for each of the 22 logical joints (`Pose3d.N`): named flag; if named, a base quaternion + a **periodic uniform
  cubic B-spline** (C2, as `PSpline` in the gait fit) of the rotation vector relative to the base, int16 control points
  with a per-channel scale; root translation (3 channels, int16, 0.05 mm); grip; foot pitch L/R; ground shift speed
  (treadmill moves). Channel K (control points) chosen per channel by the baker: the fewest that keep ≤ 0.05° / 0.1 mm
  from the generator (a still channel is K = 1).
- Contacts: event list (bit as `Move3d.FOOT_L…KNEE_R`, plus new `HIP`, `BACK`, `SHIN_L/R`, `HEAD`), start/end times.
- Props: up to 4 instances: `kind` (rigid mesh id from the index, or `line` = a capsule between two tracked points for a
  band/strap), attach (world or logical joint), and either a fixed transform or 6 spline channels.
- Caps: ≤ 64 KB, ≤ 96 channels, K ≤ 512, ≤ 64 events, ≤ 4 props; every value finite; base quaternions unit within
  1e-4; period 0.5-60 s. A file failing any check is deleted and the exercise keeps its drawing (and its last good file).
- Size (estimate, to be measured in P2): 2-4 KB per move per body deflated → ~0.6-1.4 MB for all 185 moves × 2 bodies;
  a user downloads only their body's files (~0.3-0.7 MB).
- Player (`:core` `MovePlayer`, ~300 lines): evaluates splines into `Pose3d` + contacts + prop transforms; 0 B per frame;
  `BodyDeformer`, `HumanRenderer`, `PosedBody` raycast, `HairSag`, muscle highlight are unchanged consumers.

Generator: the current Kotlin motion code (`Motion3d`, `*Clips`, `SplitSolver`, `PlankSolver`, `GaitSolver`,
`BodyFrame`, gait JSON) moves to a JVM-only Gradle module `tools/motion` that the app does not depend on. It reads the
published body packs (as the core tests do now), runs the solvers and bakes `.kmove` files. M5 (motion replay in 3D)
will need some IK in the app; P2 must not delete pieces M5's design needs (check with the M5 plan before removal; keep
`H3Math`, `Skeleton`, two-bone IK helpers in `:core`).

---

## 6. Automatic downloads

### 6.1 What downloads by itself (decided by size)
Rule: **a file is automatic if it is ≤ 2 MB and belongs to a feature the user has opened; bigger files stay on tap.**

| Item | Size | Automatic? |
|---|---|---|
| Signed index | ~20-60 KB | yes, from first app open |
| Move files + props for the chosen body | ~2-4 KB per move, props ≤ 100 KB total | yes, from first app open (tiny; makes 3D instant once a body is in) |
| Chosen body + probe | 1.2-1.4 MB + probe | yes, from the first app open (D2 decided by Rohit, Dec 31, "Download by itself": the preselected body, changeable on the 3D card or in Settings; after a Delete, again on the next 3D open) |
| Muscles pack for the chosen body | 0.98 MB | **yes**, same set as the body (< body size; a one-tap Skin/Muscles switch that then waits would feel broken). CC BY-SA file stays download-only, never in the APK; credit unchanged |
| Other body | 1.2-1.4 MB | no; downloaded when the user switches body, old one deleted after the new one is installed |
| Food data packs, food photo model (19 MB) | — | **no, stay on tap** (unchanged) |

### 6.2 When it checks
- On app open (`ProcessLifecycleOwner` ON_START): enqueue `content-sync` (unique, KEEP) only if ≥ 24 h since the last
  successful check, or ≥ `min(24 h, 1 h × 2^failures)` since a failed one. No periodic background job.
- Settings → Downloads → "Check now" and the 3D card's "Download now" bypass the throttle (30 s minimum gap).
- The sync: fetch index → verify → diff (by SHA-256) against `InstalledPacks` → download changed/missing files for the
  automatic set, smallest first (moves, props, then body, then muscles) → verify each → atomic install → GC.

### 6.3 Network rules
- New shared setting **Settings → Downloads**: "Download 3D files automatically" (default **on**) and "Wi-Fi only"
  (default **off**). Constraint: `UNMETERED` if Wi-Fi only is on **or Android Data Saver is on**
  (`ConnectivityManager.restrictBackgroundStatus == ENABLED`), else `CONNECTED`; always `setRequiresStorageNotLow(true)`
  and `setRequiresBatteryNotLow(true)` for automatic runs.
- Auto-download off ⇒ the app makes **no** automatic connection at all (not even the index); taps still work.
- **Existing users' Wi-Fi choice:** the old 3D store wrote `wifi_only` on *every* settings save (body, tone, quality),
  so a stored `true` cannot be told apart from the old default. Rule: an old stored `false` is kept (same as the new
  default); an old stored `true` is **not** carried over. The new store writes the key only when the switch itself is
  touched, so from now on a stored value is always a real choice. Only test phones ever ran release-17/18 (no Play
  release yet); the release note says "Wi-Fi only is now off; turn it on in Settings → Downloads".
- Whether the food downloads share this one Wi-Fi only switch is D3.
- A tap of "Use mobile data (1.4 MB)" on the card runs once on any network (foreground use is allowed under Data Saver),
  like today's `mobileDataOnce`.

### 6.4 Files on the phone
- Verify every file against the signed index's SHA-256 before install (existing `PackDownloader`) and again on load
  (body/muscle inner pins as today; moves/props by file hash).
- A failed or interrupted download **keeps the old file**; the new one is installed by atomic rename only after all checks;
  the old file is deleted only after the renderer no longer has it open (swap at the next 3D load).
- Low storage: WorkManager's storage-not-low hold plus our own check (free ≥ 2 × size + 20 MB); state `SPACE` on the
  card ("Needs 3 MB free"). We never delete a working file to make room.
- GC after each sync and at app start: delete files in `noBackupFilesDir/human3d/` not referenced by the verified index
  for the chosen body (or the bundled index), never the file currently open. Settings → 3D view → Delete still removes all.

### 6.5 What the user sees
- 3D card, small line under the view/poster (only while something the user needs is missing; silent updates otherwise):
  - "Getting 3D… 45%" (progress, `liveRegion` polite)
  - "Waiting for Wi-Fi" + **Use mobile data (1.4 MB)** (Wi-Fi only on, or "Data Saver is on" wording)
  - "Offline. 3D downloads when you're online." + **Try again**
  - "Not enough space (needs 3 MB)." + **Try again**
  - Exercise whose move is listed but not yet here: "3D for this exercise is downloading"; not listed: drawing only, no promise
- First open: the setup card keeps the body choice (O2: Female preselected); picking starts the download at once (no
  separate Download tap), with the size shown.
- Settings → Downloads: the two switches, "Last checked …", **Check now**, storage used, and one line: "Kinetry checks
  GitHub for new 3D moves at most once a day when you open it. Nothing is uploaded."
- EN + HI for every string; TalkBack reads state changes; big-text layouts in screenshot tests.

### 6.6 Privacy, Data safety, in-app wording (must ship with P1)
- `docs/privacy-policy.md`: replace "uses the internet only when you tap" with: Kinetry checks GitHub by itself at most
  once a day when you open it (one small file) and downloads 3D files (bodies, moves, muscles) automatically unless you
  turn this off; on mobile data unless Wi-Fi only is on or Data Saver is on; GitHub sees your IP address and the file
  requested; the request carries a plain `Kinetry` User-Agent with **no app version**; nothing is uploaded. Update the
  permissions table (Internet / Network state reasons) and the "Downloads" section.
- `docs/data-safety.md`: answers unchanged (no data collected or shared; IP not used); add the automatic check to the
  traffic description and to real-phone checks (new: no traffic with auto-download off; at most one index fetch per day;
  Data Saver waits for Wi-Fi; Wi-Fi only waits; only GitHub hosts in a capture).
- In-app: Settings → Downloads line above; 3D setup card one line; Settings → About → Privacy reflects the new policy.

---

## 7. Milestones

Order: finish in-flight work first (M4 fix round → merge; gait accuracy recheck → merge), then P0 → P1 → P2 → P3. The
logo (L) is pack-side and runs in parallel from now. Every milestone goes through the full loop (implementer → code
reviewer + UI/UX critic + tester on `wip/X-tests` → fixer → recheck → merge to main → CI green). Content batches also end
with a beta publish, then a stable promote.

### P0 — app support + signed index (no automatic behaviour yet)
Build: `ContentKeys` (K1 public key, K2 public key if D1), `ContentIndex` (envelope verify → strict parse → caps → text
checks → URL builder from tag + plain name → format/minApp filter → seq store), bundled signed index in assets replacing
the build-time copy of `human3d-manifest.json`, `Human3dManifest` split into reader `format` (5) vs content `release`
(v5/v6…), `Human3dPacks` reads pins from the verified index, `publish-index.yml` (separate signing job, environment
`content-publish`, beta/stable, dispatch only from main), the CI build step that verifies the bundled envelope, GC and
"pinned release" protection check, key generation + secret set (local copy shredded), first stable index (seq 1 = today's
v5 pins + muscles pins once M4 is merged).
Acceptance:
- App with no network shows exactly what release-18 + M4 show (bundled index); taps download via index pins.
- Tampered payload, wrong key, wrong `kid`, lower `seq`, truncated/huge envelope, unknown `alg`, non-GitHub or
  other-repo tag, `../` names, oversize entries, unsupported `format`, `minApp` > ours → all rejected or ignored, old
  index kept, nothing deleted.
- Size gate: AAB ≤ +40 KB over the M4 merge (platform crypto, no new library).
Tests: JVM `ContentIndexTest` (golden envelope signed by a test key; RFC-style vectors; every rejection above; seq
persistence across restart; bundled floor after clear), `ContentUrlTest` (attack list as `AllowedHostsAttackTest`),
fuzz on the envelope/payload parser (as `KMeshFuzzTest`), CI test that the bundled envelope verifies with the shipped
key, workflow lint that the signing job has no checkout of build tools, Robolectric `Human3dPacks` on index pins.

### P1 — automatic downloads
Build: `ContentSync` worker (replaces `Human3dWorker`; body, probe, muscles, props, moves), throttle state, Data Saver
check, Settings → Downloads (auto on, Wi-Fi only off, Check now, last checked, storage), Wi-Fi setting migration (§6.3),
3D card status line + buttons, muscles in the automatic set, GC, daily byte budget, privacy policy + Data safety + in-app
wording, real-phone checks added to `docs/real-phone-tests.md`.
Acceptance:
- Fresh install, open 3D, pick Female: body + probe + muscles + moves arrive with no further tap; airplane mode
  afterwards: all 3D moves and muscles still play.
- Only changed files download (a republished index that changes one move fetches one file; logs/telemetry-free test via
  a fake fetcher counting requests).
- Wi-Fi only on → waits on mobile data; Data Saver on → waits; "Use mobile data" works once; auto off → zero requests.
- Failed/corrupt download keeps the old file and the 3D view keeps working; low storage shows SPACE and deletes nothing.
- Index checked at most once per 24 h on app opens; failures back off.
- Unused files deleted (old body after a switch, superseded move files) without touching the file in use.
Tests: `ContentSyncTest` with `TestServer` (diff, resume, 404 during index swap, hash mismatch, gzip bomb, partial body
install then process kill, two app opens racing, cancel during install, byte budget), WorkManager test driver for
constraints (UNMETERED under Wi-Fi only / Data Saver; storage/battery), settings migration tests (old `true`, old
`false`, never set, set after upgrade), Robolectric UI tests for every card state (EN/HI, big text, TalkBack text),
screenshot tests of the card and Settings → Downloads, `NetGuard` tests unchanged and green, real-phone checks 26 (no
other traffic), new checks for auto off / once a day / Data Saver.

### P2 — move the 17 existing moves, props and mappings into packs
Build: `tools/motion` JVM module (generator moved out of `:core`), baker → `.kmove` per move per body, props baker
(dumbbell and goblet bell as `.kprop`, our own work), `MovePlayer` in `:core`, `Moves3d` replaced by index lookups
(exercise map, archetype map, captions, credits from the index; `MuscleMap.kt` stays in the app: **dropped from the plan** in P2 fix round 1, it maps the catalog's 16 muscle tags to mesh groups and covers them all, and every P3 exercise is in the catalog),
**bundled move pack in assets for the 17 moves × 2 bodies** (same format, listed in the bundled index; replaced by
downloaded versions when newer), `moves3d.yml` publish workflow with the pre-publish gates below, gait JSON removed from
the APK. Step 0 of P2: a dry branch measures the AAB with the generator removed vs with the bundled pack added.
Space, honestly: the 17 moves as data (~60-80 KB compressed, both bodies) cost about what the removed generator code +
gait JSON free (~55-75 KB compressed, estimate). So P2 is **about size-neutral**; what it frees is the future: today each
new batch would add ~20-50 KB of code (the ~0.18 MB left ≈ 4-6 batches), after P2 every batch costs **0 APK bytes**.
Not bundling the 17 would free ~60 KB but makes 3D depend on one online sync after the update; rejected for the
"offline must not get worse" rule.
Pre-publish gates (CI, on the baked files played through the app's own `MovePlayer` + `BodyDeformer`, both bodies; any
failure blocks publish):
- parity with the generator: ≤ 0.05° per joint, ≤ 0.1 mm root, at 400 times per move;
- loop seam: pose and velocity continuous at period → 0;
- contacts: planted points slide ≤ 1 mm until lift, nothing below the floor by > 0.5 mm, IK miss 0 (generator);
- smoothness: angular velocity jump at keys ≤ 0.2 °/s, angular acceleration ≤ the move's `maxAccel`;
- joint limits (knee ≤ 150°, dorsiflexion ≤ 38°, hip flexion ≤ 130°, elbow, spine ranges per move), CoM inside support
  for static moves (built in P2 fix round 1: `tools/motion` MoveGatesTest, every move whose contacts never change);
- props: hands on handles within the 2 mm band (`BellSdf`), hands ≥ 2 mm apart, no prop-body overlap; line props
  within length limits;
- self-penetration and the knee/elbow 145 checks of the deformer, muscles outside-skin gate (M4) on 10 poses per move
  (built in P2 fix round 1: MoveGatesTest, both bodies and LODs; the squat family's back ribs are capped where they are,
  1-17 mm through the back at the bottom, a muscles pack fix);
- no solver glitch bridged unless listed (P2 fix round 1: `MoveBaker.ALLOWED_BRIDGES`, empty; a new one fails the bake);
- file checks: caps, finite values, text checks, rig hash = the body pack's;
- old-reader check: the previous released app's reader (kept as a frozen test jar per format) reads the new index and
  ignores what it can't play (built in P2 fix round 1: `tools/content/readers/reader-release-23.jar` + freeze.py,
  OldReadersTest in moves3d test and in content-index.yml's readers job before sign);
- P3 note: `.kmove` format 1 keeps one base rotation per joint and refuses rotation vectors over 3 rad, so a joint that
  turns more than ~170° from its base within one loop can't be baked (check rolls and flows such as sun salutations;
  a format 2 with per-segment bases if one needs it);
- render goldens (front/side posters at still time) + turntable MP4 per move, for the UI critic.
Acceptance: all 17 moves look the same as release-18/M4 (render goldens within the existing tolerance; parity numbers
above); airplane-mode upgrade from a phone with v5 body installed keeps all 17 moves; core tests that covered the clips
now run in `tools/motion` and still pass; AAB delta ≤ +10 KB over P1 (target ≤ 0).

### P3 — the remaining exercises in batches (most used first)
Each batch: generator code in `tools/motion` (new solver families when needed: lying/kneeling/seated contacts,
one-leg balance, hanging, flight phases, flows), props as data, captions EN/HI, muscle tags, through the full loop, then
beta publish → his phone if he wants → stable. No app update. Order by plan weight (how often each exercise appears in the
22 plans, days per week counted; Kinetry has no analytics, so this is the usage proxy).

**B1 Yoga and floor basics (still or slow; lying, kneeling, seated, one-leg contacts; mat)** (13 moves, plan weight 150):
Corpse pose (`corpse_pose`), Child's pose (`child_pose`), Cat-cow (`cat_cow`), Supine twist (`supine_twist`), Mountain pose (`mountain_pose`), Easy pose (`easy_pose`), Seated forward fold (`seated_forward_fold`), Tree pose (`tree_pose`), Thunderbolt pose (`thunderbolt_pose`), Legs up the wall (`legs_up_wall`), Downward-facing dog (`downward_dog`), Triangle pose (`triangle_pose`), Warrior II (`warrior_2`)

**B2 Most-used floor strength and stretches** (14 moves, plan weight 83):
Glute bridge (`glute_bridge`), Kneeling hip flexor stretch (`kneeling_hip_flexor`), Supported fish (`fish_pose`), Puppy pose (`puppy_pose`), Low lunge (`low_lunge`), Dead bug (`dead_bug`), Cobra pose (`cobra_pose`), Open book (`open_book`), Standing quad stretch (`standing_quad_stretch`), Wall slides (`wall_slides`), Side plank (`side_plank`), Halfway lift (`halfway_lift`), Knees-chest-chin (`knees_chest_chin`), Standing forward fold (`standing_forward_fold`)

**B3 Hip and back mobility** (16 moves, plan weight 55):
Figure-four stretch (`figure_four`), 90/90 hip stretch (`hip_90_90`), Knees-to-chest (`knees_to_chest`), Bridge pose (`bridge_pose`), Superman hold (`superman`), March in place (`march_in_place`), Wall calf stretch (`calf_stretch_wall`), Frog stretch (`frog_stretch`), Knee-to-wall ankle mobility (`knee_to_wall`), Leg swings (`leg_swings`), Overhead triceps stretch (`overhead_triceps`), Quadruped shoulder circles (`scapular_cat`), Standing side bend (`standing_side_bend`), Lying hamstring stretch (`supine_hamstring_strap`), World's greatest stretch (`worlds_greatest_stretch`), Happy baby (`happy_baby`)

**B4 Free weights (barbell, bench, kettlebell meshes as data)** (21 moves, plan weight 45):
Dumbbell shoulder press (`dumbbell_shoulder_press`), Barbell back squat (`back_squat`), Bulgarian split squat (`bulgarian_split_squat`), Dumbbell bench press (`dumbbell_bench_press`), Dumbbell Romanian deadlift (`dumbbell_romanian_deadlift`), Incline dumbbell press (`incline_dumbbell_press`), Overhead dumbbell triceps extension (`triceps_extension`), One-arm dumbbell row (`dumbbell_row`), Barbell bent-over row (`barbell_row`), Barbell bench press (`bench_press`), Barbell deadlift (`deadlift`), Barbell overhead press (`overhead_press`), Farmer's carry (`farmer_carry`), Step-up (`step_up`), Barbell front squat (`front_squat`), Barbell hip thrust (`hip_thrust`), Romanian deadlift (`romanian_deadlift`), Single-leg Romanian deadlift (`single_leg_rdl`), Dumbbell skull crusher (`skull_crusher`), Renegade row (`renegade_row`), Kettlebell swing (`kettlebell_swing`)

**B5 Upper-body mobility, chair and wall** (21 moves, plan weight 32):
Warrior I (`warrior_1`), Band pull-apart flow (`band_pull_apart_flow`), Chair spinal twist (`chair_spinal_twist`), Cross-body shoulder stretch (`cross_body_shoulder`), Doorway chest stretch (`doorway_chest_stretch`), Neck rotation (`neck_rotation`), Neck side stretch (`neck_side_stretch`), Chair upper back extension (`seated_thoracic_extension`), Shoulder rolls (`shoulder_rolls`), Thread the needle (`thread_the_needle`), Ankle circles (`ankle_circles`), Standing hip circles (`hip_circles`), Pelvic tilts (`pelvic_tilts`), Side lunge (`lateral_lunge`), Walking lunge (`walking_lunge`), Couch stretch (`couch_stretch`), Cossack squat (`cossack_squat`), Hip CARs (`hip_cars`), Inchworm (`inchworm`), Standing roll-down (`roll_down`), Shoulder CARs (`shoulder_cars`)

**B6 Yoga, the rest (flows, balances, deep bends)** (34 moves, plan weight 30):
Seated butterfly (`butterfly_stretch`), Dancer pose (`dancer_pose`), Eagle pose (`eagle_pose`), Garland pose (`garland_pose`), Half moon (`half_moon`), High lunge (`high_lunge`), Lizard pose (`lizard_pose`), Pyramid pose (`pyramid_pose`), Raised leg pose (`raised_leg_pose`), Reverse tabletop (`reverse_tabletop`), Reverse warrior (`reverse_warrior`), Standing half wheel (`standing_backbend`), Warrior III (`warrior_3`), Supported warrior III (`warrior_3_chair`), Bound angle (`bound_angle`), Goddess pose (`goddess_pose`), Head-to-knee pose (`head_to_knee`), Seated twist (`seated_twist`), Sphinx pose (`sphinx_pose`), Staff pose (`staff_pose`), Sun salutation A (`sun_salutation_a`), Sun salutation B (`sun_salutation_b`), Four-limbed staff (`chaturanga`), Dolphin pose (`dolphin_pose`), Extended side angle (`extended_side_angle`), Locust pose (`locust_pose`), Pigeon pose (`pigeon_pose`), Side plank (yoga) (`side_plank_pose`), Upward-facing dog (`upward_dog`), Wide-legged forward fold (`wide_leg_forward_fold`), Crow pose (`crow_pose`) *, Wheel pose (`wheel_pose`) *, Bow pose (`bow_pose`) *, Camel pose (`camel_pose`) *

\* deep bends / arm balance: built last in B6; if the body's deformation gates fail at these ranges they move to the
not-suited list (drawing stays) rather than ship looking wrong.

**B7 Cardio and jumps (flight phases: no foot on the floor)** (19 moves, plan weight 20):
Mountain climber (`mountain_climber`), High knees (`high_knees`), Lateral shuffle (`lateral_shuffle`), Bear crawl (`bear_crawl`), Plank shoulder tap (`plank_shoulder_tap`), Burpee (`burpee`), Step-back burpee (`step_back_burpee`), Butt kicks (`butt_kicks`), Jumping jack (`jumping_jack`), Jumping lunge (`jump_lunge`), Plank jack (`plank_jack`), Skater hop (`skater`), Squat jump (`squat_jump`), Tuck jump (`tuck_jump`), Step touch (`step_touch`), Step jack (`low_impact_jack`), Shadow boxing (`shadow_boxing`), Sprint intervals (`sprint_intervals`), Stair climb (`stair_climb`)

**B8 Core on the floor** (17 moves, plan weight 20):
Bicycle crunch (`bicycle_crunch`), Bird dog (`bird_dog`), Russian twist (`russian_twist`), Standing calf raise (`calf_raise`), Hip hinge drill (`hip_hinge`), Crunch (`crunch`), Donkey kick (`donkey_kick`), Flutter kicks (`flutter_kicks`), Hollow hold (`hollow_hold`), Lying leg raise (`lying_leg_raise`), Reverse crunch (`reverse_crunch`), Side-lying leg raise (`side_lying_leg_raise`), Single-leg glute bridge (`single_leg_glute_bridge`), V-up (`v_up`), Wall sit (`wall_sit`), Boat pose (`boat_pose`), Bodyweight good morning (`bodyweight_good_morning`)

**B9 Pushes, pulls, hangs and bands (pull-up bar, bench, band as a line prop)** (15 moves, plan weight 4):
Incline push-up (`incline_push_up`), Hanging knee raise (`hanging_knee_raise`), Pull-up (`pull_up`), Band pull-apart (`band_pull_apart`), Standing band chest fly (`band_chest_fly`), Band pass-through (`band_pass_through`), Bench dip (`bench_dip`), Chin-up (`chin_up`), Decline push-up (`decline_push_up`), Band face pull (`face_pull`), Inverted row (`inverted_row`), Negative pull-up (`negative_pull_up`), Band Pallof press (`pallof_press`), Pike push-up (`pike_push_up`), Seated band row (`seated_band_row`)

Count: 17 done + 170 in B1-B9 + 15 not suited = 202.

**Not suited for 3D (the drawing stays):**

| Exercise | Plan weight | Why |
|---|---|---|
| Alternate nostril breathing (`alternate_nostril_breathing`) | 8.5 | breath work; the move is fingers on the nose, our hands only curl round a grip |
| Belly breathing (`belly_breathing`) | 7.0 | breath work; nothing moves but the belly |
| Humming bee breath (`bhramari_breathing`) | 7.0 | breath work; fingers over ears and eyes |
| Skull-shining breath (`kapalabhati`) | 0.0 | breath work; fast belly pumping, nothing to turn round |
| Wrist flexor stretch (`wrist_stretch`) | 2.5 | fingers pulled back by the other hand; our hands have no finger poses |
| Kneeling wrist rocks (`wrist_rocks`) | 0.0 | finger and wrist detail beyond our hand rig |
| Skipping rope (`jump_rope`) | 1.0 | the rope is the point; a rope swing would be guessed physics |
| Lat pulldown (`lat_pulldown`) | 3.5 | gym machine; machines differ a lot, a made-up one misleads |
| Seated cable row (`seated_cable_row`) | 2.0 | gym machine (cable) |
| Cable triceps pushdown (`triceps_pushdown`) | 0.0 | gym machine (cable) |
| Leg extension (`leg_extension`) | 0.0 | gym machine |
| Leg press (`leg_press`) | 0.0 | gym machine |
| Lying leg curl (`lying_leg_curl`) | 0.0 | gym machine |
| Rowing machine (`rowing_machine`) | 1.0 | gym machine |
| Stationary bike (`stationary_bike`) | 1.0 | gym machine |

P3 acceptance per batch: every move passes the P2 pre-publish gates on both bodies; UI critic passes posters + turntable
clips (front, side, 3× close-up of hands/feet/contacts); captions EN/HI + muscle tags present; props credited as our own
work; beta index on a debug build plays every move; stable promote; APK unchanged.

### L — logo on the clothes (human3d-v6, pack-side)
Source: the app's own icon (`app/src/main/res/drawable/ic_launcher_foreground.xml`: stick figure in a squat, hip-angle
arc, ground line), rasterised in the pipeline (own vector → supersampled mask; no font, no wordmark).
Placement (projected from the rest pose in 3D, so it reads the right way from the front and from behind, never mirrored):
- Male tee (slate): **chest** small on the wearer's left, ~7 cm wide, ~10 cm below the shoulder line; **upper back**
  centred, ~18 cm wide, top ~6 cm below the collar.
- Female racerback top (teal): **chest** small centred between the front scoop and the under-bust band (~5-6 cm, fits the
  panel); **upper back** on the racerback's centre panel just below the strap junction, as big as the panel allows
  (~9-11 cm), kept where skin stretches ≤ 1.2× in reach/squat (as the straps).
- Ink: both tops are dark, so the figure is printed in off-white (≥ 4.5:1 against the cloth) and the arc in a lighter
  orange of the icon's hue (≥ 3:1); the thin ground line is dropped on the small chest print; strokes thickened ×1.4 on
  the chest print only if the 1024 albedo makes them < 2 texels wide. Matte print with a 0.3 mm raised edge in
  `normal.ktx`; baked into `albedo.ktx` + `normal.ktx` + skin mask stays 0 there (no tint on the print).
- Moves with the body by construction (it is in the skin texture). Meshes and rig unchanged → muscles3d bind stays valid,
  baked moves stay valid (same `rig`/`mesh` hashes).
Acceptance (sheets in screens/3d-logo, both bodies): rest front/back, squat bottom back, push-up bottom, overhead reach,
lunge, walk mid-stance; 3× zoom close-ups chest and back; Deep and Light tones (print unchanged by tone); muscle view (glass
skin: print must not float or double); ETC2 fringe around the print measured as in v5 (texels > 0.06 in a 4-texel band
≤ v5's garment-edge figures); orientation test (render crop correlates with the logo better than its mirror); zip ≤ 2.5 MB.
If the 1024 atlas is too soft at 3× zoom, L2 (app code, only P0+ apps): a small SDF logo map + decal UVs as an optional
kmesh attribute — decided from the L sheets, not before.
Delivery: published as `human3d-v6` (prerelease); reaches phones through the signed index (P0's bundled index or P1's
sync). release-17/18 keep v5 (their pins); never delete `human3d-v5`. Credits/Licences: "Kinetry logo © Kitewise; not
covered by the body pack's licence."
**Fix round 1 (logo review S5): the first signed index must list `human3d-v5` beside the current body release.** The
logo landed as format 6 (`human3d-v6`), then format 7 (`human3d-v7`, fix round 1); release-17..21 accept body formats
{1..5} only, so an index that lists only v6/v7 gives them no body entry and they fall back to their bundled v5 section
(fine today, but a later index that drops their bundled pins would leave them without bodies). So the first signed index
(content-index.yml, P0/P1) carries one `human3d[]` entry per format still in use: v5 (format 5, for release-17..21) and
the newest (format 7; v6 may be dropped once v7 is pinned, no shipped app pins v6). Never delete `human3d-v5`.

---

## 8. How this fits with what's in flight
- **M4 muscles** (`wip/3d-muscles`, fix round in progress): finish and merge as planned (its on-tap download stays until
  P1). P0's first index includes its pins; P1 moves it into the automatic set; `MuscleMap.kt` tags stay in the app
  (dropped from P2: they are catalog tags, not motion). Muscles bind to the body mesh hash, so the logo (texture-only) doesn't touch it.
- **Gait accuracy** (`wip/3d-m3-gait`): recheck + merge before P2, so P2 bakes the accurate walk/jog.
- **Size cap:** release-18 AAB +2,776,526 B over release-6; with M4 +2,823,237 (≈ 177 KB left of 3,000,000). Budget:
  P0 ≤ +40 KB, P1 ≤ +30 KB, P2 ≈ 0 (≤ +10 KB), P3 0 per batch, L 0 (pack only). Leaves ≈ 100 KB after P2.
- **M5 replays in 3D:** stays app code (it retargets the user's own pose data); keep the IK helpers it needs (§5).

---

## 9. Owner decisions (only his)
- **D1 Recovery key:** keep one offline recovery key (one OpenSSL command on his laptop, private file in his password
  manager, he sends us only the public half) so a leaked signing key can be replaced without an app update? Recommended:
  yes. If no: he keeps nothing; a leak means an app update.
- **D2 First 3D download: DECIDED** (Rohit, Dec 31, his words: "Download by itself"): on a new install the first body
  downloads automatically, with no Get 3D tap, using the body the app preselects (Female); users can still change the
  body. It follows the automatic rules: Automatic 3D downloads on, Wi-Fi only off by default, Data Saver waits for
  Wi-Fi, low battery waits, Cancel holds. Built in P2 fix round 1 (`ContentSync.firstBody`).
- **D3 One Wi-Fi only switch:** use the same switch (off by default) for the food data / photo model taps too
  (recommended, one switch), or leave the food ones as they are (on by default)?
- **D4 Publishing new moves:** publish after our checks with no click from him (recommended, as with releases), or require
  his approval click in GitHub for each content publish?
- **D5 Not-suited list:** OK that breathing exercises, wrist stretches, skipping rope and the 8 gym-machine exercises keep
  the drawing only?
