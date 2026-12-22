# Review: wip/d0 (ef08c2b) - :core:designsystem refactor

Verdict: **PASS** (no blockers, no majors)

## Checked
- Moves are pure renames: theme (3), kit (11), PoseGlyph, 3 fonts. Only change in moved files is `import app.klabs.kinetry.R` -> `app.klabs.kinetry.designsystem.R` (Controls, Inputs, Kit, Measures, Reorder, Type, PoseGlyph). Fonts 100% identical.
- Strings: the 21 strings removed from app `values/` and `values-hi/` match the 21 added in designsystem exactly (names and text, en + hi). No duplicates left in :app, none lost. `nonTransitiveRClass=true`, so app callers use `DsR` (CoachScreen, Replay*, ExerciseDetail, FirstRun); `angle_torso` correctly stays in app R. No XML `@string/`/`@font/` refs to moved resources in :app.
- `disciplineRes/disciplineLabel` moved to DisciplineLabels.kt, same package, identical body. No behaviour change found.
- Gradle: library plugin added to catalog/root, module api-exposes :core + Compose BOM/ui/material3/icons; minSdk/compileSdk/JVM 17 match app. tools/core-test only reads core/src, unaffected by the nested module.
- Release: CI runs :app:bundleRelease and assembleRelease (minify + shrinkResources) and is green. Fonts are referenced from code via R.font, so the shrinker keeps them. No proguard rules reference moved classes; a library needs no consumer rules here.
- CI compare step: runs only off main; exits 0 if no screenshots or no ci-screens-main; non-strict mode always returns 0; strict only for wip/d0* and wip/refactor-*. Screens dir is flat (339 PNGs), matching `os.listdir`. Keep-screens and keep-log steps are `if: always()`, so a strict failure still saves output; screens-diff.txt is copied into ci-output.
- fetch-fonts.yml, THIRD_PARTY_LICENSES (font path) and README (modules, screenshot check) are updated and correct. Licence texts stay in app/assets/licenses.
- Secrets: nothing secret in the diff (no keys, tokens, keystores).

## Minor (non-blocking)
1. compare.py: an unexpected PNG (16-bit, interlaced, corrupt) raises an exception -> exit 1 -> with `pipefail` it fails a normal wip branch even in report-only mode. Suggest try/except per file and report "undecodable" instead.
2. compare.py: `decoded += diff is not None` doesn't count byte-different-but-pixel-identical files, so MAX_DECODE doesn't bound that case (slow, not wrong).
3. Strict branches compare against the latest ci-screens-main, so a refactor branch behind main can fail after main changes screens; rebase first (worth a line in README).
