# X200 Pro Qwen3-VL offline VLM experiment — 2026-12-03

## Scope

- Device target: vivo X200 Pro V2405A / MT6991, 12GB RAM, 256GB storage, Android 16.
- App package: `com.vobich.bluestar.qwenoffline`.
- Model: Arm-optimized Qwen3-VL-2B-Instruct, Q4_K_M text decoder plus Q8_0 vision projector.
- Runtime: pinned llama.cpp ARM64 build; CPU baseline, CPU optimized, Vulkan vision+CPU language, Vulkan full-offload.
- This is a separate experiment branch. No production BlueStar source, OpenOCR v0.4.8 baseline, or frozen release is modified.

## Reused implementation

Base branch: `exp/multi-ocr-vlm-lab-20261201`, commit `619be6d69b1bda9449509eb56f0990d9248a6df6`.

Reused:
- `qwen-gguf-lab/app/src/main/java/com/vobich/bluestar/qwengguflab/LabActivity.java`: local llama.cpp process lifecycle, loopback authenticated HTTP, image import, streaming response, local TTS, memory/phase diagnostics, Vulkan proof.
- `qwen-gguf-lab/instrument_native.py`: native image-decode, tokenize, vision-encode and GPU/CPU assignment diagnostics.
- Existing verified CPU ARM64 binaries from Actions run `46470179918`, artifact `qwen-gguf-android-v013`.
- Existing Vulkan cross-compilation recipe from `.github/workflows/qwen-gguf-android-lab.yml`.

Adaptations:
- One fixed Arm Qwen3-VL-2B model pair; remove all in-app external model downloads.
- Import-only model workflow with exact file length and SHA-256 verification.
- Add `--jinja` to llama.cpp server startup because the Arm model's embedded Qwen3-VL chat template must be applied.
- New application ID to allow side-by-side installation with the previous multi-model lab.
- Retain local loopback only for Java-to-native process communication. Android INTERNET permission remains necessary for this local TCP socket; no external endpoint is used.

## Model source

Repository: `Arm/qwen3-vl-2b-instruct-q4-k-m-ggml-llama-cpp-vivo-x300`

Pinned revision prefix: `52703b1`; build resolves and records the full revision.

Files:
- `Qwen__Qwen3-VL-2B-Instruct_llamacpp_optimized.gguf` — Q4_K_M text decoder, approximately 1.11GB.
- `Qwen__Qwen3-VL-2B-Instruct_llamacpp_optimized_mmproj.gguf` — Q8_0 vision encoder/projector, approximately 445MB.

The two files are a matched pair. The GGUF files are not embedded in the APK.

## First test protocol

1. Import both GGUF files and verify that both are marked as validated.
2. Select CPU optimized (engine B), 4 threads, default image-token budget, and one fixed sample image.
3. Run a scene-understanding prompt and a Chinese sign/text prompt; record outputs without assuming perfect OCR accuracy.
4. Repeat the same image with 6 threads and compare time, PSS, and thermal state.
5. Only after CPU baseline succeeds, test Vulkan vision+CPU language and full Vulkan. Require runtime device and heavy-op evidence; never count CPU fallback as GPU success.
6. Enable airplane mode and repeat the same requests.
7. Run a 10-minute repeated-image/multi-turn stability check and record memory, heat status, process exits, and TTS callback timing.

## Acceptance boundary

- CI success proves compilation and static package checks only.
- No X200 Pro hardware performance, thermal, accuracy, or GPU result is claimed until the user installs and tests the APK on the actual phone.
- Arm's published benchmark is from vivo X300 and is not an X200 Pro performance guarantee.
