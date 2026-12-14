# SCALP 4X RY — Android app

Native Android application built with Kotlin and Jetpack Compose.

## Current screen scope

- Dashboard overview and latest-decision placeholder
- BUY / SELL / WAIT cards
- Locked four-factor weight display
- M1 and system connection status
- Signal panel with current decision gates
- Signal history and market-outcome placeholders

## Build locally

Requires JDK 17 and Android SDK platform 35.

```bash
cd app/android
gradle :app:assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

GitHub Actions also builds the debug APK and uploads it as
`scalp-4x-ry-debug-apk`.

## Integration status

This first Android build is a native UI shell. It does not yet connect to a
market-data provider or the Python analysis service, and therefore shows
placeholders rather than fabricated live scores or signal history. No broker
orders are sent. The four-factor weights and decision gates are displayed
without modification.
