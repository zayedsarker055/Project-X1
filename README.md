# Project X1

Project X1 is a lightweight Android command assistant. Interpretation runs locally with deterministic Kotlin rules, a small string-similarity fallback, and a user-approved alias store. It does not use a model, network service, or Internet permission.

## Build and install

```sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The app targets Android 12 (API 31), supports Android 6.0 and newer, and uses no native libraries, so the APK does not depend on an arm64-only ABI. The debug APK is suitable for local installation; a release APK needs a user-managed signing key.

## Supported commands

- `Open YouTube` (reports unavailable if YouTube is not installed)
- `Open Settings`
- `Open Downloads` (opens Android's folder picker)
- `Find PDF files` (opens Android's PDF picker)
- `Show battery information`
- `Turn on flashlight` / `Turn off flashlight` (requires explicit approval and camera permission)

Exact matches are executable. Approximate matches ask for confirmation and never execute automatically. Users can explicitly approve a phrase as an alias; aliases are stored locally. Unsupported commands are reported without attempting an action. Android picker/app launches are reported as accepted handoffs, not as verification of what the user later selected or saw.

The command parser and execution controller are separate. Actions are dispatched through `CentralExecutionController`; the UI reports the returned state and errors rather than treating an unverified outcome as success.

## Validation notes

Unit tests cover exact and alias matching, typo clarification, unsupported input, context expiration, and sensitive-action classification. Actual installation, behavior, memory use, and latency on a Redmi A1 remain device checks.
