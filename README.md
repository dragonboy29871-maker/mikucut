# MikuCut (early development build)

Native Android video-editor project targeting Android 10+ (API 29+). The Samsung Galaxy Tab A 10.1 (SM-T515) is an older-device compatibility target.

## Implemented in this milestone
- Dark, tablet-friendly editor shell
- Video import using Android's document picker
- Video preview with playback controls (Media3 ExoPlayer)
- MP4 export using Media3 Transformer
- Export choices: source, 720p, 1080p, and 4K UHD (2160-pixel short side)
- Full-frame Gaussian blur export: off, soft, medium, strong
- Offline AI object detection using the bundled Google ML Kit object-detection model
- AI prompt matching against labels detected in the video's opening frame
- Saves completed exports into `Movies/MikuCut`
- No watermark, subscription checks, API key, or online account requirement

## Important AI limitation
The AI is now a working on-device **object-finding** first milestone, not a finished object-removal tool. It can detect supported labelled objects in the opening frame and match simple prompt words to those labels. It does not yet track the object through the clip, create a segmentation mask, or reconstruct the background. Those are required before the app can truthfully offer automatic video object removal. See `AI_STUDIO_ROADMAP.md`.

## 4K note
The 4K option requests a 2160-pixel short side while preserving source aspect ratio. Actual successful 4K encoding depends on device encoder capabilities, source format, thermal limits, storage and RAM. Upscaling does not restore missing detail. The SM-T515 may not reliably encode 4K; test short clips first.

## Build
Open this folder in Android Studio and allow Gradle sync. Then choose **Build > Build Bundle(s) / APK(s) > Build APK(s)**. The debug APK will be at `app/build/outputs/apk/debug/app-debug.apk` after a successful build. The project uses Android Gradle Plugin 8.13.2, Kotlin 2.2.20, Java 17 and compile SDK 36.

## Not implemented yet
Multi-clip timeline editing, trimming/splitting UI, audio tracks, text overlays, transitions, selective blur/masking, filters, keyframes, project saving, and temporal AI object removal/inpainting.

## Offline AI status
The AI Studio can detect a prompted object in a frame and create a cleaned still-frame PNG using OpenCV inpainting. It does not yet remove objects from the complete video. See AI_STUDIO_ROADMAP.md for limitations and remaining work.

## Offline AI status (development build)

MikuCut's chosen AI architecture is documented in `AI_ENGINE_DESIGN.md`.
The project now includes an ONNX Runtime-based LaMa adapter and local model-store
helper. These are integration components, not a finished video-removal feature.
The MobileSAM ONNX encoder/decoder and LaMa model weights are not bundled in
this snapshot, and the current UI still uses the earlier single-frame detector
and OpenCV rectangle cleanup. Full-video prompt removal is not yet implemented.

The target-device profile prioritises the Galaxy Tab A class of hardware:
512px AI analysis, sequential frame processing, one worker, optical-flow mask
propagation, and independent 4K output encoding. Performance and stability must
be measured on the actual tablet before enabling higher-quality defaults.

## Installing the LaMa model (better frame cleanup)
Download `lama_fp32.onnx` from https://huggingface.co/Carve/LaMa-ONNX onto the device, then tap
**Install LaMa model** in the AI card. The app verifies its SHA-256 before using it; without it, cleanup
falls back to OpenCV. The ML Kit detector only knows broad categories (home good, fashion good, food, plant, place).
