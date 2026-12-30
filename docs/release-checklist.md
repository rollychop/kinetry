# Kinetry release checklist

> **The repo is public.** `app/upload-test.jks` and its password are public, so it must never sign a Play upload. Use a new upload key kept only in GitHub repository secrets. Never commit real keys, tokens or passwords.

> **DRAFT.** Items marked **[You]** need Rohit: they involve the Play Console account, money, legal checks, secrets or publishing. Items marked **[Build]** can be done in the repo once he says go. Nothing here has been done yet.

## 1. Name and identity

- [ ] **[You]** Decide the name. "Kinetry" is a suggestion: search Play Store and Play Console for the same or a close name, check a domain, and run a trademark search (India, plus any other launch market).
- [ ] **[You]** Confirm package id `in.klabs.kinetry` before the first upload; it can never change afterwards.
- [ ] **[Build]** If the name changes: `app_name` in strings, README, docs, store listing.

## 2. Play Console app

- [ ] **[You]** Create the app in Play Console under the Kitewise developer account: default language English (India or US), App, Free or Paid (see 6).
- [ ] **[You]** If the developer account is a personal one created after November 2023, Play requires a closed test with at least 12 testers for 14 days before production. Check whether this applies to the account.
- [ ] **[You]** Turn on Play App Signing (default for new apps).

## 3. Upload key and release build

- [ ] **[You]** Create an upload key (`keytool -genkeypair -v -keystore kinetry-upload.jks -keyalg RSA -keysize 2048 -validity 10000 -alias kinetry`), keep the file and passwords somewhere safe outside the repo.
- [ ] **[You]** Add GitHub repository secrets (the build reads them as environment variables, see `app/build.gradle.kts`):
  - `KT_UPLOAD_KEYSTORE_BASE64` — the `.jks` file in base64 (the workflow decodes it to a file and passes its path as `KT_UPLOAD_KEYSTORE`)
  - `KT_KEYSTORE_PASSWORD` — store password (the build uses the same value for the key password, so set both the same when creating the key)
  - `KT_KEY_ALIAS` — e.g. `kinetry`
- [ ] **[Build]** Add a release workflow (manual trigger): decode the keystore, `./gradlew :app:bundleRelease`, check the merged release manifest has no `INTERNET`, attach the `.aab` to a draft GitHub release. There is no release workflow yet; CI only checks that an unsigned bundle builds.
- [x] **[Build]** Versions come from CI: for `release-N` (N = the release workflow's run number), `versionCode` = `KT_VERSION_CODE` = 1000 + N and `versionName` = `KT_VERSION_NAME` = `<versionBase>.N` (`release/version.properties`, e.g. 0.1.13), printed in each release's notes and `version.json`. The release workflow fails if the new code isn't above the latest release's. Debug builds carry the latest release's N (`0.1.12-debug`, code 1012), so codes compare. Local builds get code 1 and `<versionBase>.0-local`. Bump `versionBase` (major.minor) by hand for a big release; N keeps counting.
- [ ] **[You]** A Play AAB built on your computer (until the real key is in CI): `KT_VERSION_CODE=$((1000 + N)) KT_VERSION_NAME=0.1.N ./gradlew :app:bundleRelease`, with N above the last release's. Every release build without `KT_VERSION_CODE` fails; `-PktLocalVersion=true` makes a throwaway one with code 1 (never upload it: Play refuses a code it has seen, and the in-app updates compare codes).
- [ ] **[You]** Never rename `.github/workflows/release-build.yml`: GitHub restarts `run_number` for a renamed workflow, which would reuse release numbers and version codes (the workflow then fails on its version check).
- [ ] **[You]** Upload the first `.aab` to internal testing in Play Console.

## 3b. In-app updates

**The rule:** no Play install stays on an outdated build for more than N days after it first saw any update. N is 14 by default (`kinetry.update.forceAfterDays` in Gradle, `BuildConfig.UPDATE_FORCE_AFTER_DAYS`). Days are the larger of Play's staleness count and the day the app itself first saw an update, so the rule holds whether or not a newer release resets Play's count. The first-seen day is cleared after the update, or after two "no update" answers in a row on different days (a halted rollout or a pulled release); a first-seen day in the future (a clock that was ahead) is pulled back to today.

**Priority table (fixed for good, it lives in every installed copy):**

| Play in-app update priority | Compulsory after |
|---|---|
| 0–2 (also every manual Play Console upload) | 14 days |
| 3 | 7 days |
| 4 | 3 days |
| 5 | At the next safe moment |

Higher priority only ever makes it stricter; there is no "never". The soft card starts on day 3 (day 2 when N ≤ 7, day 0 when N ≤ 3), the countdown 3 days before N; "Later" can't push past the countdown, and the countdown can be put away for the day only. Nothing shows during a workout, camera coach, timer, diet edit, import/export or Health Connect flow, nor on the first launch after onboarding.

**What "compulsory" means (the compromise):** a full-screen update whenever the update can be installed right now (Play reachable, enough storage, Play allows it). It can't be skipped by backing out of Play's screen: Back sends Kinetry to the background and the screen is back on every resume and cold start. Only when the update truly can't happen (offline, Play missing or unreachable, low storage or battery, Play says not now, Play's update screen closed or failed twice in a row, a download that hasn't moved for 30 s) does it offer "Continue for now", and it comes back at the next check (not at a resume). "Back up my data" is always on the screen. An immediate update left open in Play is reopened by itself once per run. A finished flexible download installs silently only when the whole app is in the background (never while a file picker, share sheet, the Chrome sheet or Play's screen is open, never during a session or a rest timer). A determined user can stay offline to put it off; forcing harder would lock people out of their own on-phone data, which Kinetry won't do. GitHub builds are never forced.

**Per release (the pipeline):**
- [ ] **[You]** Pick how soon in `release/update-policy.properties` (`forceAfterDays=14|7|3|now`), or with the release workflow's manual run input. The workflow maps it to the priority, carries forward the highest priority of any release in the last 14 days (reading the release list page by page until it reaches past the window, and failing the run rather than guessing when it can't) (Play doesn't say whether it combines skipped versions' priorities by max or by latest; this keeps both safe) and prints both in the release notes.
- [ ] **[You]** Internal-only test builds get priority 0 (manual run, "Internal test build only"): a priority is sticky across tracks, so a test build at 5 would force every production user.
- [ ] **[You] Optional, Play upload by API:** priority can only be set through the Play Developer API, not in Play Console. To let the workflow upload to the **internal** track with the priority, create a Google Cloud service account with access to the app in Play Console (Users and permissions → Invite → service account e-mail, "Release to testing tracks"), make a JSON key, and add it as the repository secret `PLAY_SERVICE_ACCOUNT_JSON`. Without the secret the `play-upload` job is skipped. Promotion to production stays yours in Play Console. It only works once the real upload key signs the AAB. `r0adkll/upload-google-play` is pinned to a full commit (v1.1.5); check the diff before moving the pin. The secret is read only by the `play-upload` job, which has read-only repository access.
- [ ] **[Build]** Each release gets a `version.json` (`{schema, versionCode, versionName, tag, certSha256}`), published draft-first so `releases/latest` never lacks it; the workflow checks it. GitHub builds read it only when the user taps "Check for updates on GitHub".
- [ ] **[You]** When the real key replaces the public test key, GitHub users can't update over the old build: the app's GitHub check sees the new `certSha256` and says "This update needs a reinstall. Export your data first". Mention it in that release's notes.
- [ ] **[You]** What's-new text (`whats_new_item_*` strings) for each release: plain changes, no medical claims.
- Recovery tool for emergencies: Play Console → "Prompt users to update" (dismissible, needs App Bundle and Play App Signing).

## 3c. 3D content index signing key

The 3D view reads its pins (body packs, muscles, later moves and props) from a content index (reviews/3d-packs-plan.md
§3). The APK carries one (`tools/content/index-payload.json`, rebuilt by `python3 -I tools/content/build_index.py`).
A newer index can come from GitHub only if it is signed with a key whose public half is in the app. Until you do the
steps below the app trusts **no** key (`ContentKeys.K1_SPKI` is an empty placeholder) and uses only its bundled index,
and the publish workflow's signing job is skipped. Nobody but you makes or holds the private key: never commit it,
paste it in a chat or send it to anyone.

- [ ] **[You]** On your own computer, outside the repo, make the key pair (P-256, ES256):
  `openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out kinetry-content-k1.pem`
- [ ] **[You]** Its public half, two forms: `openssl pkey -in kinetry-content-k1.pem -pubout -out k1.pub.pem` and the one-line
  form `openssl pkey -in kinetry-content-k1.pem -pubout -outform DER | base64 | tr -d '\n'`.
- [ ] **[You]** GitHub → repository Settings → Environments → New environment **`content-publish`**. Deployment branches
  and tags: "Selected branches and tags", add `main` only. (Optional, owner decision D4: add yourself under Required
  reviewers, so every publish waits for your click.)
- [ ] **[You]** In that environment add the secret **`CONTENT_INDEX_KEY`** = the whole private key file, BEGIN/END lines
  included: `gh secret set CONTENT_INDEX_KEY --env content-publish --repo rollychop/kinetry < kinetry-content-k1.pem`.
  An environment secret, not a repository secret: only the workflow's `sign` job (environment `content-publish`, run
  from main) can read it, and nobody can read it back.
- [ ] **[You]** Repository Settings → Secrets and variables → Actions → Variables: add **`CONTENT_INDEX_KID`** = `k1`
  (`gh variable set CONTENT_INDEX_KID --body k1 --repo rollychop/kinetry`). Until it is set the `sign` job is skipped.
- [ ] **[You or Build]** Put the public key in the app (public halves are safe to share): commit `k1.pub.pem` as
  `tools/content/keys/k1.pub.pem` and paste the one-line form into `K1_SPKI` in
  `core/src/main/kotlin/app/klabs/kinetry/core/packs/ContentKeys.kt` (the line marked PLACEHOLDER). `ContentCryptoTest`
  fails if the two differ; the signing script refuses a secret that doesn't match the committed public key. Only apps
  built after this step accept downloaded indexes.
- [ ] **[You]** Delete the private key file from your computer (`shred -u kinetry-content-k1.pem`, or move it to your
  password manager if you want to be able to set the secret again). If the secret is ever lost, make a new pair as `k2`
  (secret, variable `k2`, `tools/content/keys/k2.pub.pem`, `ContentKeys`) and ship an app update; installed apps keep
  their last good index meanwhile.
- [ ] **[You]** Keep 2-factor sign-in on your GitHub account: a leaked key alone can't push content (the app only fetches
  release assets of rollychop/kinetry), a leaked key plus write access to the repo can.
- [ ] **[You]** Publish: Actions → "Content index publish" → Run workflow on `main`, channel `beta` (debug builds read
  `index-beta.json`); once beta is checked, run it again with channel `stable` and **promote** ticked: that re-signs
  the live beta payload as it is (only seq, channel and time change; its signature and the diff are checked), so release
  builds get exactly what was checked. Without promote a run signs the payload built from main. Every run takes a seq
  above every published one (it stops if it can't read what is live, and checks again right before the upload) and
  records that seq on main (commit "Content index: seq N published").
- [ ] **[You]** Never delete the releases `python3 -I tools/content/pinned_releases.py` lists (`content-index`, and every
  `human3d-vN` / `muscles3d-vN` a shipped app pins). The publish workflow fails if one is gone.
- [ ] **[You] If the key leaks:** delete the `CONTENT_INDEX_KEY` secret at once, make `k2` as above, add `"k1"` to
  `ContentKeys.REVOKED`, ship the app update, then publish with `k2`. (Owner decision D1, a second offline recovery key
  that can rotate the signing key without an app update, is not built yet.)

## 4. Real-phone tests

- [ ] **[You]** Run the checks in [real-phone-tests.md](real-phone-tests.md) on at least one low-end and one mid-range phone, including **check 12 (zero network traffic)** and **check 21 (release build)**. Note phone, Android version and result for each.
- [ ] **[Build]** Tune `CoachThresholds` only from check 4's numbers.
- [ ] **[You]** Ask a native Hindi speaker to read the Hindi UI and exercise text.

## 5. Privacy policy and store assets

- [ ] **[You]** Host [privacy-policy.md](privacy-policy.md) on a page under klabs.in (for example `klabs.in/kinetry/privacy`), fill in the effective date, and enter the address in Play Console.
- [ ] **[Build]** Link that address from Settings → Privacy once it exists.
- [ ] **[You]** Store listing from [store-listing.md](store-listing.md): name, short and full description, contact email hello@klabs.in.
- [ ] **[You]** Any screenshot or graphic of the 3D view's **Muscles** mode (README, store listing, feature graphic) is CC BY-SA 4.0 material: show the muscles credit with it ("Muscles: Écorché, CC BY-SA 4.0, based on BodyParts3D © DBCLS CC BY 4.0 and Z-Anatomy CC BY-SA 4.0") and say the image is under CC BY-SA 4.0 (THIRD_PARTY_LICENSES.md, "Muscles pack").
- [ ] **[Build]** Before any upload: `python3 -I tools/release/check_no_bysa.py <the .aab> <the .apk>` must print "no anatomy data" (R16: no CC BY-SA muscle data in the app). Gradle runs it after every local `assembleRelease` / `bundleRelease` (`checkNoBySa*` tasks; needs `python3` on the PATH), and CI on every build.
- [ ] **[You]** Store graphics: 512 × 512 icon, 1024 × 500 feature graphic, 2–8 phone screenshots (order in the store listing draft; images from `docs/screens/`). **[Build]** can make the feature graphic and crop screenshots on request.

## 6. Pricing

- [ ] **[You]** Decide: free, paid upfront, or free with a one-time unlock. Free → paid is not allowed on Play later; paid → free is.
- [ ] **[You]** If any paid option: set up a payments profile and merchant account in Play Console.
- [ ] **[Build]** A paid unlock means Play Billing: then recheck the merged manifest for `INTERNET`, and update the data safety, content rating ("purchases of digital goods") and privacy policy drafts.

## 7. App content forms in Play Console

All drafted in [data-safety.md](data-safety.md). **[You]** fill them in:

- [ ] Privacy policy URL
- [ ] Data safety (no data collected or shared)
- [ ] Content rating questionnaire
- [ ] Target audience (18+ suggested)
- [ ] Ads: no ads
- [ ] App access: no login needed
- [ ] **Health apps declaration**: fitness features only, no medical claims, Health Connect not used
- [ ] News / government / financial features: none

## 8. Before pressing publish

- [ ] **[You]** Internal test install from Play works, the camera coach counts reps on the Play build.
- [ ] **[You]** Review the listing preview in Console.
- [ ] **[You]** Roll out to closed testing, then production. **Publishing is yours alone.**
