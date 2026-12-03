# BlueStar YOLOE-26n host probe v0.0.1

This is a **separate research-only branch** based on
`exp/bluestar-smart-finder-phone-cpugpu-v006-20261202`.

It does not edit the production app, the completed offline app, or the v0.0.6
phone-camera package. It does not add a model to the Android APK.

## What this probe verifies

1. Official `yoloe-26n-seg.pt` checkpoint loading.
2. Text-prompt inference using English and Chinese public-sign descriptions.
3. Visual-example prompting using two manually boxed restroom pictograms in a
   reference photo, then searching for similar pictograms in a different photo.
4. CPU inference latency, model/checkpoint hashes, peak host memory, boxes,
   confidence scores, masks, and annotated output images.

This is a host-side proof of capability, **not** an Android or vivo X200 Pro
performance result. No accuracy claim is made from this small sample set.

## Run

```bash
python -m pip install -r yoloe-lab/requirements.txt
python yoloe-lab/probe.py --output yoloe-lab/out
```

The first text-prompt run downloads the YOLOE-26 MobileCLIP2 text encoder
(approximately 254 MB) and may install the Ultralytics CLIP helper. The visual
prompt path does not require that text encoder. Run the probe once online
before attempting any air-gapped deployment.

## Prompt set

English:
- men's restroom sign
- women's restroom sign
- accessible restroom sign
- emergency exit sign
- elevator sign
- stairs sign

Chinese:
- 男卫生间标识
- 女卫生间标识
- 无障碍卫生间标识
- 紧急出口标识
- 电梯标识
- 楼梯标识

English and Chinese are evaluated as separate prompt profiles so the report
can show whether the text encoder handles both languages equally well.

## Visual prompt setup

The probe creates three deterministic, copyright-free PNG fixtures locally:
- a reference scene with separate male and female restroom pictogram panels;
- a differently arranged restroom scene used as the visual-prompt target;
- a six-panel facility scene containing restroom, accessible restroom, exit,
  elevator, and stairs pictograms for text-prompt tests.

Two bounding boxes around the male and female reference panels are supplied
as separate visual prompt classes. YOLOE labels the returned classes as
`object0` and `object1`; the probe maps those IDs back to the reference
order in the report.

These fixtures verify the model/API path and prompt plumbing only. They are
not photographs of real public signs, and results on them must not be treated
as real-world accuracy. After the pipeline runs, test with real user-captured
signs at varied angles, distances, lighting, and backgrounds.

## Real-photo pilot benchmark v0.1

Run the real-photo pilot with:

```bash
python yoloe-lab/real_world_benchmark.py --output yoloe-lab/out/real-world
```

The script compares three distinct inference modes on a small set of actual
Wikimedia Commons photographs:

1. Prompt-free checkpoint: `yoloe-26n-seg-pf.pt` (automatic vocabulary detection).
2. Text-prompt checkpoint: `yoloe-26n-seg.pt` (multi-class and one-class search prompts).
3. Visual-prompt checkpoint: `yoloe-26n-seg.pt` (real restroom and elevator sign examples).

The pilot includes restroom pictograms, an all-gender accessible restroom sign,
airport elevator/toilet wayfinding, an Osaka station elevator pictogram, an
illuminated exit sign, and a real rice-and-vegetable dish. Source page, author,
and license are recorded in the generated JSON report. The photos are downloaded
at run time and are not committed to this repository.

This is a qualitative pilot only. There are no ground-truth bounding-box
annotations, so the output must not be described as mAP, precision, recall, or
overall recognition accuracy. Host CPU latency is not vivo X200 Pro performance.
The images are useful to reveal obvious prompt failures and category confusion;
a larger, annotated and user-captured dataset is still required.

## Important Android deployment constraint

Ultralytics documents ONNX, LiteRT, OpenVINO, TensorRT, CoreML and RKNN export.
However, an exported YOLOE model is **static**: text classes or visual prompt
embeddings are baked into the exported weights. A loaded export cannot accept
new `set_classes()` or `visual_prompts` at runtime. Therefore:

- a fixed text vocabulary can be exported as one Android model;
- a fixed set of visual examples can be exported as another model;
- arbitrary user-selected visual examples at runtime require a separate
  on-device SAVPE/prompt-encoder implementation or another runtime design.

The host probe deliberately tests both flexible prompt modes before choosing
the Android architecture. Do not treat a successful static export as proof that
dynamic prompting works on the phone.

## Licensing gate

The Ultralytics package and implementation are distributed under AGPL-3.0 by default. This probe is research-only. Before shipping YOLOE in a closed-source BlueStar product, review the applicable model/code terms and obtain the appropriate commercial licensing if required; do not assume that downloading the weights grants closed-source redistribution rights.

## Next gate

Only after both prompt modes return inspectable results should we attempt
prompt-profile export and Android LiteRT/ONNX integration. The next Android
step must preserve the existing CameraX + OpenOCR + local TTS path and must
measure actual vivo X200 Pro latency, memory, and thermal behaviour.
