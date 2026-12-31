# 3D packs P1: automatic downloads (implementer report)

Branch `wip/3d-auto` (from main 3c77f625, release-21). Plan: [3d-packs-plan.md](3d-packs-plan.md) §6, §7 P1.
Rohit's words: "Make auto download this files. 3d and exercises. Maybe one hash file if hash changes download the
asset." / "Make wifi only off by default". Not merged; next: code reviewer + UI/UX critic + tester.

## What it does now

- **App open** (`KinetryApplication` → ProcessLifecycleOwner ON_START → `ContentSync.onAppOpen`, real phones only, never
  under Robolectric): reads the 3D settings, queues what the automatic set lacks (`Human3dPacks.ensureAuto`), deletes
  files no longer needed (`Human3dPacks.gc`), and queues one index check (`ContentSyncWorker`, unique work
  `content-sync`) only when due.
- **Automatic set** (once a body was chosen): body + studio light, then the muscles pack (queued by the body worker
  when it finishes). Food data and the photo model stay on tap (unchanged).
- **The one hash file**: `ContentSync.check` fetches `content-index/index.json` (debug builds `index-beta.json`),
  max 512 KB, 200 only; `ContentIndexStore.peek` (new) verifies it like `offer` but writes nothing; for every pack
  that has *some* version on the phone, only files whose SHA-256 changed are downloaded (`PackDownloader`, size + SHA +
  zip/inner-pin validation against the *new* pins); only when all are in does `offer` commit the index, then the pins
  are re-read (`refreshPins`). Any failure (404, refused signature, hash mismatch, budget) leaves the old index and the
  old files in use. One install lock covers download → commit, so gc never sees uncommitted files.
- **Today no index is fetched at all**: `ContentKeys.K1` is still empty, so `ContentIndexStore.canUpdate` is false
  and `shouldCheck` is false (not even Check now). The automatic set runs on the bundled pins. Once Rohit adds the key
  (release-checklist §3c), index checks start with no app change.
- **Throttle** (`core/packs/ContentSyncState`, `noBackupFilesDir/content/sync`): due if ≥ 24 h since the last good
  check; after failures `min(24 h, 1 h × 2^(n-1))`; a check that started and never ended: 1 h; clock went back: due.
  Check now: not twice in 30 s. **Budget**: automatic downloads ≤ 30 MB per 24 h window (taps not counted).
- **Versions side by side**: every 3D pack entry's id and file name now carry its SHA's first 12 hex digits
  (`h3d-body-f-<sha12>`, `<sha12>-body-f.zip`); `installedFile` also finds pre-P1 installs under their plain id, so
  existing users don't re-download.
- **GC**: keeps the current pins of the light, the chosen body and its muscles; while the chosen body isn't in yet,
  the other body's current files stay (it keeps working); no body chosen: deletes nothing; then any file no entry
  names. Runs after each install, after each check and on app open.
- **Network**: `Human3dPacks.constraints`: UNMETERED when Wi-Fi only **or Data Saver**
  (`restrictBackgroundStatus == ENABLED`) is on, unless "Use mobile data this time"; storage not low always; battery
  not low for automatic runs. User-Agent is now a plain `Kinetry` (no version) for all 3D downloads (`SafeHttp.noVersion()`).
- **Auto off** → no automatic connection at all (no index, no body/muscles); taps still work.
- After a failed safety check (FAILED with `bad…`) the automatic set waits for a tap instead of refetching the same bad
  bytes on every open.

## Settings (EN + HI)

- Settings → 3D view: **Automatic 3D downloads** (default **on**) and **Download on Wi-Fi only** (default **off**,
  subtitle says Data Saver also waits), Check now + "Last checked …" (or the once-a-day line), privacy line rewritten.
- Migration (plan §6.3): the old `wifi_only` key was written on every save, so its `true` isn't carried over; a stored
  `false` equals the new default. New keys `wifi_only_choice` / `auto_download` are written only when their switch
  changes. **Note for the coordinator:** the brief said "existing users who already picked a Wi-Fi setting keep it";
  an old `true` can't be told from the old default, so only choices made from P1 on are kept (as the plan says). Only
  test phones ran 17–21.
- Body switch in Settings with auto on downloads the new body at once (the old one stays until it's in). **Delete 3D
  files** also clears the chosen body, so nothing re-downloads by itself until the next 3D open (D2).

## 3D card states

- First open (D2): body pick + Wi-Fi only + **Get 3D (size)** (size = body + light + muscles, since the muscles follow
  by themselves) + one line "The body and its muscle view download now and then update by themselves…". With auto off
  the old "Download (size)" stays.
- After that the card only shows progress ("Downloading… x of y"), a wait reason (Wi-Fi / **"waits for Wi-Fi because
  Data Saver is on"** / connection / free space, with Use mobile data this time where it helps) or the error with
  **Try again** (manual retry). The Muscles card keeps its own Download button as a manual retry.

## Owner decision D2: DECIDED (Rohit, Dec 31: "Download by itself")

Was built here as the safer default (the first body only after the first 3D open and a Get 3D tap). Rohit's decision:
**on a new install the first body downloads automatically, with no Get 3D tap, using the body the app already
preselects (Female); users can still change the body.** It follows the existing rules: Automatic 3D downloads on, Wi-Fi
only off by default, Data Saver waits for Wi-Fi, low battery waits, Cancel holds. Built in P2 fix round 1 on
`wip/3d-motion-pack` (`ContentSync.firstBody` on the first app open; the 3D card has no Get 3D step, only progress, a
wait reason, Try again after a failure, Download after a Cancel, and the body to change; after a Delete in Settings
the files come again on the next 3D open).

## Docs

`docs/privacy-policy.md` (new "Downloads (3D view)" section, intro, permissions table), `docs/data-safety.md`
(traffic line), `docs/real-phone-tests.md` checks 85–90, in-app privacy lines (`privacy_line`, `privacy_line_play`,
`camera_setup_privacy`, `h3d_privacy`) EN + HI.

## Tests

- core (local): `ContentSyncStateTest` 8 (once a day, interrupted check, backoff 1/2/4/8/16/24 h, clock back, Check
  now gap, restart/broken file, budget window), `ContentPeekTest` 3 (peek = offer's checks, writes nothing, pins,
  canUpdate). Core packs 67/0.
- feature (Robolectric, CI): `ContentSyncTest` 17 (no key → no fetch; auto off → zero requests, nothing queued; no body
  → nothing big; once a day; 404 backs off; oversize index; only the changed file downloads then commit + gc of the
  superseded file + same index again = 1 request; failed download keeps old file and index; refused signature; budget
  vs Check now; pre-P1 plain ids; gc after a body switch; gc with no body; constraints incl. Data Saver; ensureAuto
  under Data Saver queues UNMETERED once; budget holds the automatic set but not a tap; fetch 404),
  `AutoDownloadSettingsTest` 4 (never set, old true not carried, old false, choices kept and other saves don't write
  the switches). Existing 3D tests updated for the new defaults (Wi-Fi only off, Get 3D, body switch downloads).
- CI Debug build 52863987945 green on b9384c3 and 52868970856 green on 251443f4 (all unit tests, release check, size
  gate, screenshots).
- Screenshots: screens/3d-auto/ (81 first open EN/HI/big, 81b auto off, 82 Wi-Fi only, 82c Data Saver EN/HI/big, 84
  failed check, 88 settings EN/dark/HI/big, 88c downloads section EN/dark/HI/big, 89, 93c About privacy). Looked at
  each: text fits in big text and Hindi; switches read Wi-Fi only off, automatic on.

## Size

251443f4 vs release-21: APK +40,544 B, AAB −111 B (budget 600,000). AAB +2,915,748 B over release-6 (~84 KB left of
the 3 MB cap; release-21 itself was already +2,915,859).

## Not done / for the reviewers

- Index path is tested only with a test key (no real key exists); real-phone check 90 waits for the key.
- Moves/props are not downloaded yet (P2: no move format in the app; the index's moves are ignored by P0's formats).
- No shared Settings → Downloads screen for food (D3 open); the switches live in Settings → 3D view.
- Muscles card in auto mode still says "Download (size)" when it isn't fetching (acts as retry).
- `ensureAuto` reads WorkInfo with a blocking `get()` (called on IO only).
