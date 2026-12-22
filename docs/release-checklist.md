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
- [ ] **[Build]** Bump `versionCode` / `versionName` (now 1 / 0.1.0) for each upload.
- [ ] **[You]** Upload the first `.aab` to internal testing in Play Console.

## 4. Real-phone tests

- [ ] **[You]** Run the checks in [real-phone-tests.md](real-phone-tests.md) on at least one low-end and one mid-range phone, including **check 12 (zero network traffic)** and **check 21 (release build)**. Note phone, Android version and result for each.
- [ ] **[Build]** Tune `CoachThresholds` only from check 4's numbers.
- [ ] **[You]** Ask a native Hindi speaker to read the Hindi UI and exercise text.

## 5. Privacy policy and store assets

- [ ] **[You]** Host [privacy-policy.md](privacy-policy.md) on a page under klabs.in (for example `klabs.in/kinetry/privacy`), fill in the effective date, and enter the address in Play Console.
- [ ] **[Build]** Link that address from Settings → Privacy once it exists.
- [ ] **[You]** Store listing from [store-listing.md](store-listing.md): name, short and full description, contact email hello@klabs.in.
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
