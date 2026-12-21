# Kinetry

Strength, yoga, mobility and cardio in one offline Android app, with a camera form coach that runs fully on the phone. Built by Kitewise.

> Name is a suggestion (no existing app or brand found under it); check Play Console, domain and trademark before launch.

## Status

| Milestone | State |
|---|---|
| M0 Foundation: plan, licences, build, CI | in progress |
| M1 Library and plans | not started |
| M2 Training log and progress | not started |
| M3 Camera coach | not started |
| M4 Polish, Hindi, release drafts | not started |

Debug APKs: see [Releases](../../releases) (prereleases named "Debug build N").

## Screens

Screenshots of every screen (light, dark, large text) are added here as each milestone passes review.

## Docs

- [Plan](docs/plan.md) · [Design spec](docs/design.md) · [Pose research](docs/research-pose.md) · [Real-phone checks](docs/real-phone-tests.md) · [Third-party licences](THIRD_PARTY_LICENSES.md)

## Build

- Android Studio, JDK 17+. `./gradlew :app:assembleDebug`.
- `:core` (pure Kotlin) tests without the Android SDK: `gradle -p tools/core-test test`.
- CI (GitHub Actions) runs unit tests, builds the debug APK, takes screenshots and publishes a prerelease on every push to `main`.

## Privacy

No account, no internet permission. Camera frames are processed on the phone and never stored or sent.

## Safety

Kinetry gives general exercise guidance, not medical advice. Check with a doctor or physio before starting if you have an injury or health condition, and stop if you feel pain.
