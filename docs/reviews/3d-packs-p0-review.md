# 3D packs P0: code review + tester (independent)

Branch `wip/3d-packs` head 1a047dbf (base main 9ec7a4d0). Read: plan §3/§4/§7 P0, implementer report, full diff
(33 files). Tests branch: `wip/3d-packs-tests` (from 1a047dbf), author Rohit.

## Verdict: FAIL (fix round needed: 2 small must-fix, 5 should-fix)
The security core is sound: with the empty K1 placeholder no downloaded index can ever be trusted, the verifier fails
closed, URLs are app-built, and the publish workflow keeps the key in one isolated job. The fails are contract bugs
in the store ("a refusal writes nothing", "offline/never worse") that the P1 sync will hit; both are small fixes.

## Checked and OK
- **ES256**: platform `SHA256withECDSA` over the exact payload bytes before parsing; key P-256 only (order + field
  size); alg exactly `ES256`; `v` must be the number 1 (string/1.0/true/null refused, test added).
- **DER strictness**: `strictDer` refuses long-form lengths, padding, negatives, trailing bytes, r/s = 0 and >= n.
- **Key id**: regex `k\d{1,3}`, must be in the trusted map; look-alikes (`k01`, `K1`, spaces, NUL, empty) refused
  (test added). REVOKED ids are dropped from the map.
- **No unsigned fallback / placeholder**: blank SPKI -> empty map -> every envelope "unknown key"; ContentIndexes
  wraps key loading in runCatching -> empty map (fail closed). No test key in main sources.
- **Rollback**: seq 1..2^53 whole number (0, -1, 2^53+1, 2.0, "2", true refused: test added); floor = max(seq file,
  stored env, bundled); floor survives a lost seq file (test added) and a stored env of a channel the build no longer
  reads (test added).
- **URLs**: only `PREFIX + tag + plain name`; tags whitelisted; section release must be the right kind (`muscles3d-v3`
  as body release, `content-index`, `../`, v0 refused: test added); zip names with paths refused at parse (test added);
  `urls` in the index replaced. Inner LOD/texture names go through the manifests' `NAME` (no `/`).
- **Size + SHA before use**: unchanged `PackDownloader` + per-inner-file pins; P0 reads no move/prop files.
- **Format/minApp**: unsupported formats and minApp > ours ignored, highest supported wins (but see R-B3).
- **Bundled precedence**: tie goes to bundled; app update with higher bundled seq wins.
- **Offline**: P0 makes no request; bundled payload == asset (CI `--check` + Robolectric test).
- **Workflow**: dispatch only (no push/PR/schedule/pull_request_target: test added); build job `main` only and
  keyless; key named only in `sign` (environment `content-publish`; test added); skipped without the variable,
  no-op without the secret; sparse checkout of sign + keys; openssl/bash only; secret never echoed, written umask 077
  and shredded (test added); actions pinned by SHA; envelope.sh verifies with the committed public key before printing.
- **BY-SA**: bundled payload carries only pins and our credit text; bysa test reads the new asset; CI R16 scan green.
- **Size gate**: APK +15,951 / AAB −4,144 vs release-20 (budget +40 KB): met. AAB ~118 KB left of the 3 MB cap.

## Must-fix
- **R-B1 a refused offer can change disk.** `offer()` renames `index.env` first, then writes `seq`; if the seq write
  fails it returns `Refused` but the new envelope is on disk and wins after a restart (also differs from memory in
  this session). Fix: on seq-write failure restore/delete the new env (or write seq first: floor ahead of the file is
  safe), or return Accepted and update memory. Test `ContentReviewTest.aRefusedOfferLeavesNoNewEnvelopeOnDisk` (@Ignore).
- **R-B2 never worse: muscles don't fall back with their body.** `muscles()` takes a newer index's muscles even when
  `human3d()` fell back to the bundled body (body format unsupported); those muscles are bound to the newer body, so
  `fits()` is false and the muscle view disappears although the bundled muscles fit. Fix: pick muscles from the same
  index as the body (or the first of current/bundled that `fits`). Test `musclesFallBackTogetherWithTheirBody` (@Ignore).

## Should-fix
- **R-B3** `pick()` only catches a duplicate format next to the current best: `[4, 5, 4]` is accepted. Use a seen-set
  as `byId` does. Test `aSectionFormatListedTwiceIsRefusedInAnyOrder` (@Ignore).
- **R-B4** body-section `credits` reach `Human3dManifest` with no text checks (bidi/control chars, any length, empty).
  Unused in the UI today, but plan §4 says all shown text is checked. Apply `isPlainText(…, MAX_CREDIT)` + a count
  cap. Test `bodyCreditsPassThePlainTextChecks` (@Ignore).
- **R-W1** `sign` job doesn't repeat `github.ref == 'refs/heads/main'`; today it relies on `build` being skipped and
  the owner's environment branch rule (owner step 3). Add it to `sign` and `record`. Python
  `test_review.test_sign_job_checks_main_itself` (skip).
- **R-W2** `gh release download content-index … || true` swallows any failure: a transient error gives a seq at or
  below the live one, the upload `--clobber`s the live index with it (up-to-date apps refuse it, fresh installs
  take it), and `record` writes it back. Fail unless the error is "release/asset not found"; re-check seq > live
  right before upload. Python `test_next_seq_does_not_swallow_a_failed_download` (skip).
- **R-W3** Plan §3.4 "promote re-signs the same payload with a higher stable seq": the workflow rebuilds stable from
  whatever main holds, so stable can differ from the beta that was checked. Add a promote mode (beta payload bytes,
  only seq/channel changed, diffed) before P2's first content batch.

## Deviations (judged)
- **Bundled index trusted via APK signature (unsigned payload):** accept. Anyone who can alter the APK can alter the
  pinned key too; signing in every build would put the secret in the build job. CI `--check` + asset test replace the
  plan's "bundled envelope verifies" step.
- **No K2 recovery key:** accept for P0 (no key yet, nothing trusted). Owner decides D1 before the real K1 goes into
  an app, because only apps that ship K2 can rotate without an update.
- **No cleanup/GC:** accept; there are no content-files yet. Required in P2 (asset cap 1,000).

## Nits
- Base64 is the JDK basic decoder: unpadded/non-canonical input is accepted ("strict base64" in the report is
  slightly over-stated; harmless, signature covers decoded bytes).
- `ContentKeys` KDoc names "ContentKeysTest"; the test is `ContentCryptoTest`.
- `ContentIndexes.get()` reads + verifies a file in the constructor; may run on the main thread (StrictMode); move to IO in P1.
- `sign` job holds the key and a contents:write token together; an upload job without the key would be tidier.
- `record` rebuilds the payload before `rebase`; a concurrent manifest change makes the pushed payload stale (Debug
  `--check` would catch it). Its push by GITHUB_TOKEN triggers no CI on main.
- `pick()` requires `minApp`, `byId` defaults it to 1: make them the same.
- Licences' `H3D_RELEASE` still comes from the build-time manifest; once P1 can switch pins, show the index's release.

## Tests added (`wip/3d-packs-tests`)
- core `ContentReviewTest` 12: 4 @Ignore bugs (R-B1..R-B4, each verified failing when un-ignored), 8 passing gaps.
  Packs tests locally: 45 run, 4 skipped, 0 failed.
- python `tools/content/test_review.py` 5: 2 skipped (R-W1, R-W2, verified failing when un-skipped), 3 passing.
  tools/content total 17 OK (2 skipped).
