# MikuCut AI Studio — current offline implementation

## Working in this build
- ML Kit bundled object detection runs locally on the device; no API key, login, or cloud upload is used.
- The prompt is matched against detector labels and the first matching instance is selected.
- OpenCV is bundled in the app and performs local Telea inpainting on the selected detected rectangle, with a small expanded mask.
- The cleaned still frame is saved as a PNG under `Pictures/MikuCut AI`.

## Important limits (do not describe these as completed)
- This is **single-frame cleanup**, not full video object removal.
- ML Kit object detection returns bounding boxes and class labels, not pixel-accurate segmentation masks. The current rectangular mask can remove some background along with the object and can leave visible smearing.
- OpenCV Telea inpainting is a classical image-reconstruction algorithm, not a generative AI model. It cannot invent complex hidden scenery reliably.
- The app does not yet track an object through time, segment its changing silhouette, inpaint every frame, or export a cleaned video.
- Prompt understanding is limited to detector-supported class labels. Descriptions such as colour, position, or scene role are not reliably grounded.

## Work still required for full video removal
1. Add a prompt-grounding model that can distinguish multiple instances and interpret attributes.
2. Add an on-device segmentation model producing pixel masks for arbitrary objects.
3. Track and stabilize masks across frames to prevent flicker.
4. Add temporal inpainting that uses neighbouring frames as context.
5. Integrate a memory-bounded decode/process/encode pipeline with cancellation, progress, and low-resolution fallback for older devices.
6. Validate quality and performance on the Galaxy Tab A 10.1 SM-T515 before claiming support.

## Offline and device requirements
All inference weights must be packaged in the APK or an optional offline model pack. No remote inference endpoint is part of the design. The SM-T515 is a constrained device: full-resolution temporal generative inpainting may be too slow or exceed available memory. A short-clip/low-resolution mode and a clear unsupported-device message will be necessary.

## Chosen implementation architecture (2026-12-01)

The project will prioritise offline use and older-device compatibility over
real-time processing. The selected stack is ML Kit object discovery + MobileSAM
prompted masks + OpenCV optical-flow propagation + LaMa ONNX inpainting +
sequential video encoding/audio muxing. The AI pass defaults to 512px analysis
and one frame worker on low-memory devices; 4K remains an export resolution,
not the AI inference resolution.

See `AI_ENGINE_DESIGN.md` for the model and runtime decisions. The LaMa ONNX
adapter and model-store helper are now in source. Model weights and the full
video pipeline are still outstanding, so the AI is not yet complete.
