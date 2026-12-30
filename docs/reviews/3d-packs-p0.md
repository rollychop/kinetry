# 3D packs P0: signed content index (implementer report)

Branch `wip/3d-packs` (from main 9ec7a4d0, release-20). Plan: reviews/3d-packs-plan.md §3, §4, §7 P0. Not merged.
No automatic behaviour, no new network request: the app still only downloads on a tap, from the pins below.

## What was built
- **`:core` `core/packs/`** (pure Kotlin, JVM-tested):
  - `ContentKeys`: pinned public keys by key id. `K1_SPKI` is an empty **PLACEHOLDER** (marked in the file), so the
    app trusts no key and never accepts a downloaded index (fail closed). `REVOKED` deny list. P-256 only.
  - `ContentEnvelope.open`: envelope `{"v":1,"kid","alg":"ES256","payload":<b64 of exact bytes>,"sig":<b64 DER>}`;
    ≤ 512 KiB envelope / ≤ 384 KiB payload, strict UTF-8, v must be the number 1, alg exactly ES256, kid `k\d{1,3}`
    and pinned, strict base64, **minimal DER with 0 < r, s < n** (blocks r = s = 0 style forgeries), then platform
    `SHA256withECDSA` over the payload bytes **before** they are parsed.
  - `ContentIndex.parse`: schema 1, `seq` 1..2^53, channel stable|beta, `repo` must be rollychop/kinetry,
    `human3d[]` / `muscles[]` sections (pins as today, via the existing `Human3dManifest` / `MusclesManifest`
    validators), `props[]`, `moves[]` (per body file: bytes ≤ 64 KiB, sha256, `rig`), `exercises{}`, `archetypes{}`,
    `credits[]`, captions EN+HI. Text checks: NFC, ≤ 160 chars (credits 400), Latin / Devanagari / common punctuation
    only, no control, soft hyphen, bidi or line-separator chars. Caps on every list.
  - **Format versions**: `ContentFormats.APP` = body packs {1..5}, muscles {1}, moves {}, props {} (readers come in
    P2). An entry whose `format` this build lacks, or whose `minApp` > our versionCode, is ignored (counted), never
    fatal; the highest supported format per id wins. An entry this build can read that fails any check rejects the
    whole index. A move file whose `rig` isn't the body's rig is not played.
  - `ContentUrls`: the app builds every URL: `https://github.com/rollychop/kinetry/releases/download/<tag>/<file>`,
    tag only `content-index|content-files|human3d-vN|muscles3d-vN`, file a plain ASCII name. Any `urls` in an index
    is replaced, never read.
  - `ContentIndexStore`: bundled payload (trusted by the APK signature) + last accepted envelope
    (`noBackupFilesDir/content/index.env`, re-verified every start) + highest seq (`.../seq`). `current()` = download
    only if its seq > bundled seq (ties go to the bundled one); `human3d()` / `muscles()` fall back to the bundled
    section when a newer index has none this build can read (never worse). `offer()` accepts only verified, right
    channel, seq above everything accepted; a refusal writes nothing. Atomic writes, envelope then seq.
- **App**: `feature/human3d` `ContentIndexes` (one store; release builds stable only, debuggable also beta);
  `Human3dPacks` takes body + muscles pins from it. Build copies `tools/content/index-payload.json` byte for byte to
  `assets/packs/index.json` (replaces the two copied manifests).
- **Bundled index**: `tools/content/build_index.py` (stdlib) writes the canonical payload (seq 1) from
  `tools/human3d/human3d-manifest.json` + `muscles3d-manifest.json` + `tools/content/index-src.json`; 4,898 B, no URL.
  Debug CI fails if it is stale; the human3d and muscles3d publish jobs now regenerate it with their pin commit.
- **Publish**: `.github/workflows/content-index.yml`, dispatch only, main only, channel beta|stable. `build` (checks,
  next seq above every published index and the bundled one, payload) → `sign` (environment `content-publish`; job
  skipped while repo variable `CONTENT_INDEX_KID` is unset, signs nothing while secret `CONTENT_INDEX_KEY` is missing;
  only a sparse checkout of tools/content/sign + keys, openssl + bash, actions pinned by commit, values via env) →
  `record` (writes the published seq back to index-src.json on main as Rohit). `tools/content/sign/envelope.sh` checks
  the signature against the committed public key before printing anything. `pinned_releases.py --check`: every
  human3d/muscles release a shipped app's bundled pins name must still exist (today: human3d-v4 (release-17),
  human3d-v5 (18-20), muscles3d-v3 (20), content-index).
- **Not done / changed from the plan**: no key generated, no secret/environment/variable created (owner steps below);
  the bundled index is an unsigned payload trusted via the APK signature (signing it would need the secret in every
  build); K2 recovery/rotation records not built (D1 open); content-files GC comes with P2 (no files yet); a body
  section keeps one release for both bodies (as the manifests do), `bytes` not `size`.

## How integrity works (short)
Only a payload signed by a pinned P-256 key, for this channel, with a seq above anything seen, from a URL the app
built on rollychop/kinetry releases, is ever used; every file it names is then checked by size + SHA-256 on download
and on load, as before. A leaked key alone can't serve content (needs repo write); with the placeholder key nothing
downloaded is trusted at all.

## Tests
- core `packs`: ContentIndexTest 24 (good path; tampered payload/sig; other key, kid; no key; alg/version; truncated,
  huge, non-UTF-8, bad base64; padded DER, r=s=0, r=n; lower/equal seq; restart; bundled floor after clear; stored
  file bent or key rotated → not used, not deleted, floor kept; app update with newer bundled wins; channel; other
  repo / non-GitHub / unknown tags; `../` and odd names; oversize; injected URLs ignored; unsupported format + minApp
  ignored, bundled pins kept; moves/props/credits/maps/captions with a P2-style reader on; rig mismatch; text checks),
  ContentCryptoTest 4 (RFC 6979 A.2.5 P-256/SHA-256 vector; P-256 only; placeholder vs keys/k1.pub.pem; the openssl
  signing script with a throwaway key → app accepts, wrong pub refused), ContentUrlTest 2 (attack list),
  ContentFuzzTest 3 (6,000 bent envelopes/payloads: only ContentIndexException; 100k-deep nesting).
  Core total 1390, 0 failed (56 skipped locally without packs).
- feature/human3d Robolectric `Human3dIndexPinsTest` 6: asset = committed payload; no network → release-20's pins and
  URLs; newer signed index changes pins (old file not "installed"); unreadable index keeps bundled pins; bad kid
  refused; shipped store trusts no key.
- python `tools/content/test_content.py` 12: payload current/canonical/no URL; seq scripts; signing script with
  openssl; workflow shape (dispatch only, main only, key only in `sign`, nothing built there, sparse checkout, env-only
  values, actions pinned by SHA); pinned releases. `tools/release` 46/46 (bysa test reads the new asset).
- CI: Debug build 52835901253 **green** on 41e87e6 (content payload check + scripts, all unit tests incl.
  `:feature:human3d` Human3dIndexPinsTest with the real packs, APK, release APK, no-BY-SA scan, network checks,
  screenshots). 3D human bodies + muscles pack workflows green (dry). The publish workflow was not run (no key; it
  must not run until the owner steps are done).
- **Size gate** (41e87e6 vs release-20): APK 92,218,633 B (**+15,951**), AAB 50,109,485 B (**−4,144**: the 4.9 KB
  payload replaces the two copied manifests). Total AAB +2,881,465 over release-6 (~118 KB left of the 3 MB cap).
  Plan budget P0 ≤ +40 KB: met.

## Owner steps (Rohit) — also docs/release-checklist.md §3c
1. On his computer: `openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out kinetry-content-k1.pem`
2. Public halves: `openssl pkey -in kinetry-content-k1.pem -pubout -out k1.pub.pem` and
   `openssl pkey -in kinetry-content-k1.pem -pubout -outform DER | base64 | tr -d '\n'`
3. GitHub Settings → Environments → new `content-publish`, deployment branches: `main` only (optional reviewers = D4).
4. Environment secret `CONTENT_INDEX_KEY` = the whole .pem:
   `gh secret set CONTENT_INDEX_KEY --env content-publish --repo rollychop/kinetry < kinetry-content-k1.pem`
5. Repository variable `CONTENT_INDEX_KID` = `k1` (`gh variable set CONTENT_INDEX_KID --body k1 --repo rollychop/kinetry`).
6. Public key into the app: commit `tools/content/keys/k1.pub.pem` and paste the one-line base64 into `K1_SPKI` in
   `core/src/main/kotlin/app/klabs/kinetry/core/packs/ContentKeys.kt` (PLACEHOLDER line); a test checks they match.
   (He can hand the public half to the build loop; never the private one.)
7. `shred -u kinetry-content-k1.pem` (or keep in his password manager). Keep GitHub 2FA on.
8. Publish: Actions → "Content index publish" → main, beta, then stable. Never delete releases listed by
   `python3 -I tools/content/pinned_releases.py`.
