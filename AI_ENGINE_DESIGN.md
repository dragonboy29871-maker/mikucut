# MikuCut AI engine decisions

## Product decisions

- Offline-first: inference runs locally; no API key, subscription, account, or cloud upload.
- Android 10 / API 29 minimum.
- Tablet-first default: analyse at 512px model input and process a small number of frames concurrently (one on low-memory devices).
- Keep source footage untouched. AI output is rendered to a new export.
- Preserve the source audio stream during the final video mux.
- Keep AI analysis resolution independent from output resolution. A 4K export is allowed, but the AI repair pass is lower-resolution on the SM-T515 to avoid memory exhaustion.
- Never silently claim an effect is active when its model weights are missing.

## Selected model stack

1. **Object discovery:** bundled ML Kit on-device object detection. It provides common object labels and boxes, but natural-language grounding is limited to its available labels. It does not understand arbitrary attributes such as every colour/relationship phrase.
2. **Precise mask:** MobileSAM (Apache-2.0 upstream), exported as separate ONNX image encoder and prompt decoder. Use the ML Kit box as the initial box prompt. The model is small relative to full SAM, but still must be benchmarked on the target tablet. Upstream says the model has about 9.66M parameters and supports ONNX export.
3. **Mask propagation:** OpenCV optical flow between sampled frames, with periodic re-segmentation to correct drift. This is the lower-memory alternative to running a full video foundation model on every frame.
4. **Background repair:** LaMa ONNX (`lama_fp32.onnx`) at 512x512, Apache-2.0 model card. It fills the masked area; it is not guaranteed to invent physically accurate hidden content.
5. **Video render:** decode frames sequentially, apply propagated masks and inpainting, encode a new video stream, then mux the original audio. Use a bounded queue and temporary-file cleanup so long clips do not require all frames in RAM.

## Model assets (not currently bundled)

The model weights are not present in this repository yet. The application source must not present the generative AI stage as ready until the following files are added, verified, and exercised on a real Android device:

- `mobile_sam_encoder.onnx`
- `mobile_sam_decoder.onnx`
- `lama_fp32.onnx`

The official MobileSAM repository documents Apache-2.0 licensing, a roughly 5M-parameter TinyViT encoder, a roughly 3.876M-parameter decoder, and ONNX export support. The LaMa model card documents the fixed 512x512 tensor contract. Model weights must retain their upstream licence notices and hashes in `app/src/main/assets/models/THIRD_PARTY_NOTICES.md`.

## Runtime implementation status

- `LaMaInpaintingEngine.kt` is the ONNX Runtime adapter for a fixed 512x512 LaMa model contract.
- `AiModelStore.kt` manages local model presence, free-space checks, and SHA-256 verification.
- Existing UI detection and OpenCV rectangle inpainting are still the older single-frame prototype; they are not yet wired to MobileSAM/LaMa or to a full video render pipeline.
- No APK has been built or device-tested in this environment. A full video implementation is not complete until model files, MobileSAM encoder/decoder inference, mask tracking, frame/audio muxing, and real-device tests are complete.

## Target device policy

For the SM-T515 class of device: default to 480p/512px AI analysis, one worker, frame sampling with optical-flow propagation, and a warning that processing may be slow. Keep 1080p and 4K output as export choices, not promises of real-time preview. If memory pressure occurs, pause and resume from the last completed frame rather than crashing or dropping the source clip.
