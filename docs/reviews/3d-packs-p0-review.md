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
  Packs tests locally: 45 run, 4 skipped, 0 failed. Full core 1402, 0 failed (60 skipped: 56 no local packs + 4 new).
- python `tools/content/test_review.py` 5: 2 skipped (R-W1, R-W2, verified failing when un-skipped), 3 passing.
  tools/content total 17 OK (2 skipped).

Commit 10d326af on `wip/3d-packs-tests` (Rohit/Rohit). Not merged.

## Fix round 1 (fixer, `wip/3d-packs`)
Merged `origin/wip/3d-packs-tests` (10d326af) first (b0a41676). Every review test runs now (4 @Ignore and 2 skips
removed); all pass. Commits Rohit/Rohit, not merged to main.

| Item | Fix | Commit | Tests |
|---|---|---|---|
| R-B1 must | `offer()`: the envelope is the commit point. Old envelope read first (unreadable -> Refused, nothing written); new envelope written (temp + fsync + rename; temp removed on any failure); then the seq file. If the seq write fails, the old envelope is put back byte for byte (or the new one removed on a fresh install) and the offer is Refused: disk, memory and a restart all keep the old index, floor unmoved (the same index can be offered again). Only if that undo fails too does it return Accepted with memory updated (disk = memory; its seq is part of the floor). Start heals a seq file left behind the envelope (crash between the writes). File steps behind `ContentIndexStore.Files` (REAL by default) so tests plant failures. | de1abfec | review `aRefusedOfferLeavesNoNewEnvelopeOnDisk`; `ContentFixRound1Test`: failed envelope write, failed seq write restores old env, fresh install removes new env, undo fails -> Accepted + restart same + seq healed, crash heal, Same/Refused write nothing |
| R-B2 must | `human3d()` and `muscles()` read one source: `current()` when it has body pins this build reads, else bundled. Muscles come from that index; if they're missing or don't fit its body, the other index's muscles are used only when they fit (every shared body `fits`); else that index's own (none drawn on a wrong body). | de1abfec | review `musclesFallBackTogetherWithTheirBody`; new: index with own body+muscles uses both, no muscles + same body keeps bundled, no muscles + new body gives null |
| R-B3 should | `pick()` keeps a seen-set of formats before the support/minApp check (as `byId`), so `[4,5,4]`, `[5,5]`, `[99,99]` refuse the index. Nit fixed too: `pick()` minApp defaults to 1 like `byId`. | 515eb7ec | review `aSectionFormatListedTwiceIsRefusedInAnyOrder`; new: unreadable duplicate, muscles duplicate, section without minApp |
| R-B4 should | Body-section credits: list of strings, at most `MAX_BODY_CREDITS` = 16, each `isPlainText(…, MAX_CREDIT 400)`; anything else refuses the index. Bundled 4 credits pass. | 515eb7ec | review `bodyCreditsPassThePlainTextChecks`; new: cap 16 ok / 17 refused, non-string, object, 401 chars, RLM, blank, credits not a list |
| R-W1 should | `sign` and `record` jobs: `if: github.ref == 'refs/heads/main' && …` (no longer rely on `build` being skipped or the environment rule). | 494fb7bf | review `test_sign_job_checks_main_itself`; `test_every_job_checks_main` (build, sign, record) |
| R-W2 should | `tools/content/sign/published.sh` (REST via gh + jq): only a 404 release or a missing asset count as "not published"; any other error, a failed asset download (no partial file) or an asset listed twice fails; stale files cleared first. Build job uses it (no `|| true`, no `gh release download`). `sign/above_live.sh`: right before `gh release upload`, the seq must be above both live indexes (unreadable live seq fails). | 494fb7bf | review `test_next_seq_does_not_swallow_a_failed_download`; `test_fix_round1.py` on a stub gh: 404, 502, partial assets, failed download, stale file, duplicate asset, bad repo; above-live 7/9 -> 9 refused 10 ok, nothing live, 502, bad JSON, string seq, bad seq args; workflow order check |
| R-W3 should | Dispatch input `promote` (boolean, default false, stable only). Build job then runs `tools/content/promote.py` on the live `index-beta.json`: envelope fields exact, kid `k\d{1,3}`, signature verified by openssl with the committed `tools/content/keys/<kid>.pub.pem`, payload canonical (`build_index.canonical`), channel beta, seq below the new one; output = beta payload with only seq/channel/published changed, checked by diffing the decoded objects. Sign job unchanged (signs the payload it is given). Checklist "Publish" step updated (beta, then stable with promote). | 494fb7bf | `PromoteTest` (throwaway openssl key): exact bytes = build(seq 6, stable), beta content kept when main moved on, refusals (tampered payload, stable source, non-canonical, unknown key, kid path, extra field, v true, not JSON, seq 5/4/0/True/2^53+1, bad stamp), no live beta fails with no output; workflow checks promote input + stable-only guard |

Results: core 1413 run, 0 failed (56 skipped: no local packs); packs tests 56/0 (ContentReviewTest 12, ContentFixRound1Test 11).
Python tools/content 37/0 (was 17, 2 skipped). Not changed: nits other than pick/byId minApp (base64 strictness, KDoc
name, `get()` on IO in P1, upload job split, `record` staleness, Licences release name) stay in TODO.

## Recheck 1 (independent, `wip/3d-packs` a108da90)
**Verdict: PASS.** Read the full diff 1a047dbf..a108da90 (16 files; main sources: only `core/packs` ContentIndex.kt +
ContentIndexStore.kt; no app/feature/asset change). All 8 new commits Rohit/Rohit. origin/main 9ec7a4d0 is already in
the branch.

- **R-B1 OK.** Envelope = commit point; failed envelope write, failed read of the old envelope, Same and Refused write
  nothing; failed seq write puts the old bytes back or deletes the new file. **Gap judged safe (no change):** when the
  undo fails too, the new envelope stays and the offer is Accepted. That envelope already passed every check
  (signature with a trusted kid, channel, parse, seq > floor), so keeping it breaks no seq/signature rule: memory =
  disk, `floor()` counts `downloaded.seq` in this session, a restart re-verifies the file and counts its seq, and `init`
  heals the lagging seq file. Refused here would be the original bug (refusal says old, restart reads new). Only
  residual: if the heal also fails on every start and the stored envelope later stops loading (channel/key change in
  an update), the floor drops back to the old seq, so an older *genuinely signed* index between the two seqs could be
  replayed; same exposure as a crash between the writes. Nit (TODO): heal from the stored file's seq even when it is
  not used.
- **R-B2 OK.** Muscles come from the body's index (`bodySource`); the other index's only if every shared body fits.
- **R-B3 OK.** Seen-set before the support/minApp check; `pick()` minApp defaults to 1.
- **R-B4 OK.** ≤ 16 strings, each `isPlainText(…, 400)` (empty/blank/bidi/non-NFC refused); bundled 4 pass.
- **R-W1 OK.** `sign` and `record` both check `refs/heads/main`.
- **R-W2 OK.** `published.sh`: only HTTP 404 release / absent asset = not published; other errors, duplicate asset,
  failed download fail (no partial file). `above_live.sh` runs in the sign job before upload (sparse checkout has
  `tools/content/sign`; jq/gh on ubuntu-24.04).
- **R-W3 OK.** `promote` stable-only guard; promote.py verifies the beta signature with the committed pub key, requires
  canonical bytes, channel beta, seq below; diff limited to seq/channel/published. Nit (TODO, before a real K2):
  promote.py doesn't consult `REVOKED`/the current `CONTENT_INDEX_KID`, so after a k1 leak a k1-signed beta whose
  pub file is still committed would be re-signed with k2; remove or ignore revoked pub files there.
- **Review tests fail on the old code:** main sources reverted to 1a047dbf → ContentReviewTest 4/12 fail (exactly
  R-B1..R-B4); old workflow without the sign scripts → test_review 2/5 fail (R-W1, R-W2). On the branch all pass.
- **Runs here:** core 1413, 0 failed (56 skipped, no local packs); packs ContentReviewTest 12/12, ContentFixRound1Test
  11/11; python tools/content 37/37; `build_index.py --check` up to date.
- **Empty K1:** `K1_SPKI = ""` unchanged → trusted map empty → every downloaded envelope refused (`blankKeysAreNeverTrusted`).
- **Offline / bundled 17 moves:** no app, feature or asset change; P0 makes no request; bundled payload unchanged.
- **Size gate:** CI c7fc6e0c (code head): APK 92,218,633 (+15,951 vs release-20), AAB 50,111,926 (−1,703); AAB
  +2,883,906 over release-6 (~116 KB left). Met.
