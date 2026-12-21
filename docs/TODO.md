# What's left

**How to mark done:** each item is a checkbox. When you fix one, tick it (`- [x]`) in the same commit or PR as the fix and add the commit link after it, e.g. `- [x] X4 ... (abc1234)`.


State on 21 Dec 2026: main builds green, debug APK on prerelease `debug-64`. Review notes from every round are in [docs/reviews/](reviews/).

## Must do before release
- [ ] **Real-phone tests.** Nothing has run on a phone yet. Work through [real-phone-tests.md](real-phone-tests.md): camera FPS and battery on a low-end phone, rep thresholds (lunge and jumping jack at 15 fps), rotation and front/back mirroring, TTS voices (Hindi voice may be missing), notifications and rest alarm, zero network traffic.
- [ ] **Replace the test signing key.** `app/upload-test.jks` (password `kinetry-test`) is in the repo only for test release builds. Make a real upload key, keep it out of git, pass it to `release-build.yml` from repository secrets, and delete the test key.
- [ ] **Your release steps** in [release-checklist.md](release-checklist.md): name and trademark check for "Kinetry", Play Console app, upload key and `KT_*` secrets, release workflow (none yet), host the privacy policy, store assets, pricing, Health apps declaration.
- [ ] **Drafts to check:** [privacy-policy.md](privacy-policy.md), [store-listing.md](store-listing.md), [data-safety.md](data-safety.md). Confirm whether Android Auto Backup must be declared.
- [ ] **Hindi content** (`app/src/main/assets/content/hi/`): needs a read by a native speaker.

## Open code findings (from [final-code-recheck.md](reviews/final-code-recheck.md))
The final code recheck found 1 major, now fixed on main (`CameraCoachRoute`: exit only claimed once the screen is resumed). No recheck has been run since that fix. Minors left:
- [ ] **X2:** a pose result that arrives after End is dropped (`camera/` pipeline). Low impact.
- [ ] **X3:** a camera set handed back to the player is matched by exercise only, not by entry, and a mismatch is dropped with no message (`PlayerRoute` decode).
- [ ] **X4:** Retry after a detector error can create a second landmarker and leak the first. Close the old one on the coach executor before creating a new one.
- [ ] **X5:** `ImageProxy.toBitmap()` still allocates every frame on phones with padded rows (`PoseAnalyzer`).
- [ ] Nits N8, N9, N14 in [int-code-recheck.md](reviews/int-code-recheck.md), e.g. a restored backup never asks for the notification permission on the new phone.

## Open UI findings (from [ui-final-recheck.md](reviews/ui-final-recheck.md), 14 minors, no majors)
- [ ] Camera: the angle pill shows `KNEE` while the cue is about the chest; show the angle behind the current cue.
- [ ] Camera: during setup the skeleton shows through the scrims of the controls and framing meter.
- [ ] Camera landscape: the side rail can cover the person if they stand right of centre.
- [ ] Hindi annotations at 13sp (theme-wide).
- [ ] Glyphs only partly improved: eagle, figure four, open book, seated twist; squat sits low in its hero tile; arms-overhead poses tilt the head back.
- [ ] The rest are listed in the recheck file.

## Not built yet
- [ ] **README screenshots.** CI makes them on every push (branch `ci-screens-main`); copy the chosen ones into `docs/screens/` with the names the README table uses (`today-light.png` etc.).
- [ ] Camera form trend chart on Progress.
- [ ] GPU delegate for MediaPipe (CPU only now).
- [ ] Health Connect sync (optional, v1.1).
- [ ] Cobra pose camera targets need checking on real people (the stick figure can't reach them).
