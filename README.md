# Project X1

Project X1 is a lightweight Android command assistant. Interpretation runs locally with deterministic Kotlin rules, a small string-similarity fallback, and a user-approved alias store. It does not use a model, network service, or Internet permission.

## Build and install

```sh
./gradlew testDebugUnitTest assembleRelease
adb install -r release/Project-X1.apk
```

The app is intended for Android 12 (API 31) and newer, supports Android 6.0 and newer, targets API 35, and uses no native libraries, so the APK does not depend on an arm64-only ABI. `release/Project-X1.apk` is a locally signed sideload build. This rebuild uses a new local signing key, so uninstall any earlier Project X1 install before installing it. The key is not stored in the repository; retain it for future in-place updates or use an organization-controlled key for releases and Play distribution.

## Supported commands

- `Open YouTube` (reports unavailable if YouTube is not installed)
- `Open Settings`
- `Open Wi-Fi settings`, `Open Bluetooth settings`, and `Open sound settings` (launches Android's corresponding settings page; does not toggle connectivity or change volume)
- `Open Downloads` (opens Android's folder picker)
- `Find PDF files` (opens Android's PDF picker)
- `Show battery information`
- `Show date and time`
- `Show device information`
- `Set timer for 10 minutes` (1 second to 24 hours; hands off to the Android Clock app)
- `Turn on flashlight` / `Turn off flashlight` (requires explicit approval and camera permission)

Exact matches are executable. Approximate matches ask for confirmation and never execute automatically. Users can explicitly approve a phrase as an alias; aliases are stored locally. Unsupported commands are reported without attempting an action. Android picker/app launches are reported as accepted handoffs, not as verification of what the user later selected or saw.

Task context is limited to the last completed target, expires after five minutes by default, and can be changed to one, five, or ten minutes from the app's timeout control. The selected timeout is stored locally.

The command parser and execution controller are separate. Actions are dispatched through `CentralExecutionController`; the UI reports the returned state and errors rather than treating an unverified outcome as success.

## Validation notes

Unit tests cover exact and alias matching, typo clarification, unsupported input, context expiration, and sensitive-action classification. Actual installation, behavior, memory use, and latency on a Redmi A1 remain device checks.
