# MikuCut cross-platform migration

This repository now contains the first integrated cross-platform foundation. It is **not yet feature parity across every platform**; the existing Android editor remains the only full editing/export interface.

## Shared engine foundation

`:shared` targets Android, JVM, iOS device and iOS simulator and contains:

- `TimelineMath`: shared timeline duration, clip start and clip lookup calculations, used by the Android app.
- `ProjectDocument`, `AssetReference`, `TimelineTrack` and `TimelineClip`: platform-neutral project schema with schema versioning and validation.
- `ProjectCodec`: shared JSON encode/decode for project metadata.
- `EditHistory`: shared command-based undo/redo with bounded history.
- `UpdatePolicy`: shared semantic-version and minimum-supported-version checks.

The portable project extension is `.mikucut`. It is a ZIP package containing `project.json` and media under `assets/`. The desktop shell can open/save this package and import assets into its package. The Android legacy JSON format is still supported by the current Android app; automatic conversion between the legacy Android model and the new portable schema remains to be completed.

## Desktop

`:desktop` is a JVM desktop starter that can be built for Windows, macOS and Linux. It provides project creation, opening/saving `.mikucut` packages, media asset import and an update check against GitHub Releases. It is a foundation, **not a finished video editor**: desktop preview, timeline manipulation, decoding, effects and export backends are not implemented yet.

## Build automation

- `Build MikuCut APK` continues to build the Android debug APK.
- `Build MikuCut All Platforms` runs shared tests and Android builds, builds the desktop distribution on Windows/macOS/Linux, and compiles the iOS simulator framework on macOS.
- `Package MikuCut Release` packages Android and desktop builds when a `v*` tag is pushed.

The iOS target is currently a shared Kotlin framework only. There is no iOS app/Xcode project, App Store signing, or iOS user interface yet. Android/iOS automatic installation must use each platform's supported distribution channel (Google Play/in-app update flow and Apple App Store/TestFlight); desktop can link users to GitHub release packages. The desktop update check currently notifies and opens the release page rather than silently replacing running binaries.

## Remaining platform work

1. Migrate Android project load/save to `ProjectDocument` while retaining legacy import.
2. Move editing operations and undo/redo from Android activity state into shared commands.
3. Build a Compose Multiplatform interface and iOS application shell.
4. Add native media adapters: Media3 (Android), AVFoundation (iOS/macOS), and a desktop FFmpeg/GStreamer backend with licensing and packaging review.
5. Implement actual desktop timeline editing, preview, effects and export.
6. Add signed installers, signing secrets, notarization, store metadata and end-to-end update tests.

## Validation status

The previous environment could not download Gradle because outbound DNS/network access was unavailable. Therefore these changes must be validated by the GitHub Actions workflows before being treated as build-verified. The macOS workflow is required for iOS framework compilation; it cannot produce an App Store-ready iOS application by itself.
