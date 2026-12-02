# MikuCut — Android video editor source

Free, watermark-free Android video editor project targeting Android 10+ (API 29+). The editing pipeline is local on the device. No AI dependencies or features. The Samsung Galaxy Tab A 10.1 (SM-T515) is a compatibility target, not a verified device.

## Layout (landscape, tablet)

Top bar (projects, resolution, Export), large preview with play/pause and undo/redo, a timeline with a fixed centre playhead, and a scrolling bottom tool strip that changes with the selection (nothing selected / video clip / audio / text). The preview plays the whole video sequence at per-clip speed, and draws an approximate text preview. Colour, filters, crop, rotation, transitions, keyframes, reverse and audio edits are not previewed; they apply at export.

## Implemented in this source snapshot (all untested on a device)

- Multi-clip sequential export (Media3 Transformer), source / 720p / 1080p, plus output aspect ratio (Original, 16:9, 9:16, 1:1, 4:3; crops to fill).
- Multi-track timeline: thumbnails, scrub by dragging, drag video blocks to reorder, drag the white handles of a selected clip to trim, drag audio/text blocks in time, drag the right edge of audio/text blocks to resize, pinch zoom, snapping, round marker between clips for transitions.
- Undo / redo (snapshot history, 60 steps).
- Multiple named projects: create, open, rename, duplicate, delete. Autosaved as JSON in app storage. Old single-project data is imported on first launch.
- Video clip properties: speed 0.25–4x, reverse, volume, rotate (90° steps), flip, crop (per edge), filters (B&W, sepia, warm, cool, vivid, vintage), brightness, contrast, saturation, hue, transition into the clip (fade via black, slide in, zoom in), start/end keyframes for zoom and pan.
- Audio clip properties: start position (parallel tracks, mixed), volume, fade in, fade out, trim start/end.
- Text: timed, with font, bold/italic, colour, size, X/Y position, background box, animation (fade, slide up, pop, typewriter).
- Full-frame Gaussian blur (project-wide).
- Export progress percentage, cancel button, save to Movies/MikuCut, share sheet.

## Known limitations

- Reverse renders the clip silent, at up to 720p and 30 fps, by decoding frames one by one. It is slow on long clips.
- Transitions are per-clip intro/outro effects (dip to black, slide, zoom), not overlapping cross-dissolves. Audio is not cross-faded between clips.
- Keyframes are two-point (start and end of clip), linear. Pan/zoom only; no rotation or opacity keyframes.
- Text is a single line; no per-character styling, no subtitle import/export.
- The preview does not play audio tracks and does not show effects, crop, colour, transitions or keyframes. They apply at export.
- Speed changes pitch along with speed.
- Mixed source aspect ratios/frame rates/codecs, HDR, very long exports and low storage need device testing. Pick a fixed aspect ratio or resolution for mixed sources.
- Audio files with unreadable duration cannot be clipped to the project length.

## Build and verification

Open `MikuCut` in Android Studio and build the debug APK, or `./gradlew assembleDebug` with Java 17, Android SDK platform 36, build-tools 36.0.0 and network access. A GitHub Actions workflow builds a debug APK on push.

This source has not been compiled against the Android SDK or run on a device. APIs were checked against the Media3 1.11.1 source, and the Kotlin was syntax-checked only. Expect to fix compile errors on the first build. Do not treat it as a verified release.

## Cross-platform development snapshot

The `shared/` module contains the first common timeline, portable project schema/codec, edit-history abstraction and update-version policy. The `desktop/` module is a basic JVM desktop shell for Windows, macOS and Linux that opens/saves `.mikucut` packages, imports media assets and checks GitHub Releases for updates. It is not yet a complete desktop editor and does not currently preview, edit or export video.

See [CROSS_PLATFORM_MIGRATION.md](CROSS_PLATFORM_MIGRATION.md) for platform status, build workflows and the remaining work. GitHub Actions now has an all-platform validation workflow and a tag-triggered release packaging workflow. The iOS job builds a shared simulator framework, not an App Store-ready iOS app.
## GitHub automatic update checks

See [GITHUB_AUTO_UPDATE.md](GITHUB_AUTO_UPDATE.md). Android and desktop clients poll the GitHub Releases Atom feed every 30 seconds while the app is active. Platform installation restrictions still apply.
