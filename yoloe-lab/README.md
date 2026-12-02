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

The reference image is Wikimedia Commons' `Restroom_signs.jpg`. Two boxes
around the male and female pictograms are supplied as separate prompt classes.
The target is a different photograph, `Restroom_sgn.jpeg`. YOLOE labels the
visual prompt classes as `object0` and `object1`; the probe maps those IDs
back to the reference order in the report.

## Test images and attribution

Images are downloaded at run time and are not copied into the APK.

- `Restroom_signs.jpg` — daveynin, Wikimedia Commons,
  CC BY 2.0:
  https://commons.wikimedia.org/wiki/File:Restroom_signs.jpg
- `Restroom_sgn.jpeg` — justinoberman, Wikimedia Commons,
  CC BY-SA 2.0:
  https://commons.wikimedia.org/wiki/File:Restroom_sgn.jpeg
- `Modern_exit_sign.jpg` — Sev6nWiki, Wikimedia Commons,
  CC0 1.0:
  https://commons.wikimedia.org/wiki/File:Modern_exit_sign.jpg
- `Elevator_Symbol.png` — NFord46, Wikimedia Commons,
  CC BY-SA 4.0:
  https://commons.wikimedia.org/wiki/File:Elevator_Symbol.png

The report records the downloaded file SHA-256 values.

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
