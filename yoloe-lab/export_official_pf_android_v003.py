#!/usr/bin/env python3
"""Export official YOLOE-26n-seg-pf to raw one-to-many ONNX for multi-label candidates.

No training, fine-tuning, pruning, quantization or vocabulary edits are performed.
nms=None is intentional: the Android app performs class-aware NMS while retaining
overlapping candidates from different classes for upper-layer ambiguity handling.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import platform
import shutil
from pathlib import Path
from typing import Any

import cv2
import numpy as np
import onnxruntime as ort
import torch
import ultralytics
from ultralytics import YOLOE
from ultralytics.data.augment import LetterBox

OFFICIAL_URL = "https://github.com/ultralytics/assets/releases/download/v8.4.0/yoloe-26n-seg-pf.pt"
MODEL_NAME = "yoloe-26n-seg-pf.pt"
EXPECTED_CLASSES = 4585
EXPECTED_MASK_CHANNELS = 32
INPUT_SIZE = 640
LOW_THRESHOLD = 0.30
PER_ANCHOR_CLASS_CAP = 5


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download(url: str, target: Path) -> None:
    import requests

    target.parent.mkdir(parents=True, exist_ok=True)
    if target.exists() and target.stat().st_size > 0:
        return
    with requests.get(url, stream=True, timeout=(20, 300)) as response:
        response.raise_for_status()
        with target.open("wb") as stream:
            for chunk in response.iter_content(1024 * 1024):
                if chunk:
                    stream.write(chunk)


def default_result_summary(result: Any) -> dict[str, Any]:
    rows = []
    if result.boxes is not None:
        for box in result.boxes:
            class_id = int(box.cls.item())
            rows.append({
                "class_id": class_id,
                "name": result.names.get(class_id, str(class_id)),
                "confidence": round(float(box.conf.item()), 6),
                "xyxy": [round(float(value), 3) for value in box.xyxy[0].tolist()],
            })
    rows.sort(key=lambda item: item["confidence"], reverse=True)
    return {"count": len(rows), "detections": rows[:100]}


def preprocess(image_path: Path) -> np.ndarray:
    image = cv2.imread(str(image_path), cv2.IMREAD_COLOR)
    if image is None:
        raise RuntimeError(f"Cannot read smoke image: {image_path}")
    image = LetterBox(new_shape=(INPUT_SIZE, INPUT_SIZE), auto=False, stride=32)(image=image)
    image = image[:, :, ::-1].transpose(2, 0, 1)
    return np.ascontiguousarray(image[None], dtype=np.float32) / 255.0


def summarize_raw_output(
    outputs: list[np.ndarray], names: dict[int, str]
) -> dict[str, Any]:
    if len(outputs) < 2:
        raise RuntimeError(f"Expected prediction and mask-prototype outputs, got {len(outputs)}")
    prediction = outputs[0]
    prototype = outputs[1]
    if prediction.ndim != 3 or prediction.shape[0] != 1:
        raise RuntimeError(f"Unexpected raw prediction shape: {prediction.shape}")
    if prototype.ndim != 4 or prototype.shape[0] != 1:
        raise RuntimeError(f"Unexpected mask prototype shape: {prototype.shape}")

    nc = len(names)
    nm = prototype.shape[1]
    expected_channels = 4 + nc + nm
    if prediction.shape[1] != expected_channels:
        raise RuntimeError(
            f"Expected raw channels 4+{nc}+{nm}={expected_channels}, "
            f"got {prediction.shape[1]}; refusing an unverified decoder layout."
        )

    # Raw one-to-many output is [1, 4 + nc + nm, anchors].
    # Keep up to five above-threshold class hypotheses per anchor in this
    # host-side smoke summary, matching the mobile decoder's bounded policy.
    scores = prediction[0, 4:4 + nc, :]
    top_indices = np.argpartition(scores, -PER_ANCHOR_CLASS_CAP, axis=0)[-PER_ANCHOR_CLASS_CAP:, :]
    top_scores = np.take_along_axis(scores, top_indices, axis=0)
    accepted = top_scores >= LOW_THRESHOLD
    accepted_count = int(accepted.sum())

    preview_positions = np.argwhere(accepted)
    preview = []
    if preview_positions.size:
        selected_scores = top_scores[accepted]
        order = np.argsort(selected_scores)[::-1][:30]
        selected_positions = preview_positions[order]
        for position in selected_positions:
            top_row, anchor = int(position[0]), int(position[1])
            class_id = int(top_indices[top_row, anchor])
            preview.append({
                "anchor_index": anchor,
                "class_id": class_id,
                "name": names.get(class_id, f"class_{class_id}"),
                "confidence": round(float(top_scores[top_row, anchor]), 6),
            })

    return {
        "prediction_shape": [int(value) for value in prediction.shape],
        "prototype_shape": [int(value) for value in prototype.shape],
        "anchor_count": int(prediction.shape[2]),
        "class_count": nc,
        "mask_channels": nm,
        "top5_per_anchor_candidates_ge_0_30": accepted_count,
        "per_anchor_class_cap": PER_ANCHOR_CLASS_CAP,
        "candidate_preview_top30": preview,
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--checkpoint", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--smoke-dir", type=Path, required=True)
    args = parser.parse_args()

    checkpoint = args.checkpoint.resolve()
    output = args.output.resolve()
    smoke_dir = args.smoke_dir.resolve()
    output.mkdir(parents=True, exist_ok=True)
    smoke_dir.mkdir(parents=True, exist_ok=True)
    if not checkpoint.exists():
        download(OFFICIAL_URL, checkpoint)

    print(f"[LOAD] {checkpoint}", flush=True)
    model = YOLOE(str(checkpoint))
    names = model.names
    if not isinstance(names, dict) or len(names) != EXPECTED_CLASSES:
        raise RuntimeError(
            f"Expected official {EXPECTED_CLASSES}-class vocabulary; "
            f"got {len(names) if hasattr(names, '__len__') else type(names)}"
        )

    labels_path = output / "labels.json"
    labels_path.write_text(
        json.dumps({str(key): value for key, value in names.items()}, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )

    smoke_images = sorted(smoke_dir.glob("*.jpg"))
    if not smoke_images:
        raise RuntimeError(f"No smoke-test images found in {smoke_dir}")

    # Retain a reference result from the official PyTorch default path.
    pytorch_results = {}
    for image_path in smoke_images:
        print(f"[PYTORCH DEFAULT REFERENCE] {image_path.name}", flush=True)
        result = model.predict(str(image_path), verbose=False)[0]
        pytorch_results[image_path.name] = default_result_summary(result)
        result.save(filename=str(output / f"pytorch_default_{image_path.stem}.jpg"))

    # Crucial: nms=None exports raw one-to-many class scores. It does not
    # select YOLOE-26's one-to-one head (that is nms=False), and it does not
    # embed the single-best-class NMS wrapper (that is nms=True).
    print("[EXPORT] official .pt -> raw one-to-many ONNX (nms=None)", flush=True)
    exported = Path(model.export(
        format="onnx",
        imgsz=INPUT_SIZE,
        dynamic=False,
        simplify=True,
        nms=None,
        device="cpu",
    )).resolve()

    final_model = output / "yoloe-26n-seg-pf-raw-multicandidate.onnx"
    if exported != final_model:
        shutil.copy2(exported, final_model)

    session = ort.InferenceSession(str(final_model), providers=["CPUExecutionProvider"])
    input_info = session.get_inputs()[0]
    output_info = [
        {"name": item.name, "shape": list(item.shape), "type": item.type}
        for item in session.get_outputs()
    ]
    if len(session.get_outputs()) < 2:
        raise RuntimeError(f"Expected two ONNX outputs for segmentation, got {len(session.get_outputs())}")

    raw_results = {}
    for image_path in smoke_images:
        print(f"[ONNX RAW MULTI-CANDIDATE] {image_path.name}", flush=True)
        tensor = preprocess(image_path)
        outputs = session.run(None, {input_info.name: tensor})
        raw_results[image_path.name] = summarize_raw_output(outputs, names)

    report = {
        "status": "completed",
        "model": MODEL_NAME,
        "official_checkpoint_url": OFFICIAL_URL,
        "checkpoint_sha256": sha256(checkpoint),
        "checkpoint_bytes": checkpoint.stat().st_size,
        "ultralytics_version": ultralytics.__version__,
        "torch_version": torch.__version__,
        "onnxruntime_version": ort.__version__,
        "platform": platform.platform(),
        "class_count": len(names),
        "labels_sha256": sha256(labels_path),
        "onnx": {
            "file": final_model.name,
            "bytes": final_model.stat().st_size,
            "sha256": sha256(final_model),
            "input": {
                "name": input_info.name,
                "shape": list(input_info.shape),
                "type": input_info.type,
            },
            "outputs": output_info,
            "provider_host_validation": session.get_providers(),
        },
        "export_path": {
            "nms": None,
            "head": "one-to-many",
            "output": "raw decoded xywh boxes + all 4,585 class scores + 32 mask coefficients, plus mask prototypes",
            "external_processing": "Android performs multi-label thresholding and class-aware NMS",
            "important_distinction": "nms=False selects the one-to-one NMS-free head and is not used for this multi-class-hypothesis experiment.",
        },
        "mobile_postprocess_policy": {
            "low_threshold": LOW_THRESHOLD,
            "high_threshold": 0.60,
            "max_classes_per_anchor": PER_ANCHOR_CLASS_CAP,
            "same_class_nms_iou": 0.70,
            "cross_class_group_iou": 0.50,
            "cross_class_candidates_are_not_suppressed": True,
            "low_score_candidates_below_0_30": "not surfaced in the mobile candidate list",
            "note": "Thresholds are experimental business-layer settings, not calibrated probabilities.",
        },
        "pytorch_default_reference": pytorch_results,
        "onnx_raw_smoke_results": raw_results,
        "notes": [
            "Original official checkpoint is unchanged; only exported runtime serialization is different.",
            "No training, fine-tuning, pruning, vocabulary modification or quantization.",
            "nms=None keeps the one-to-many output with per-anchor per-class scores for Android multi-label decoding.",
            "nms=False is a compact alternative: with agnostic_nms=False, one-to-one top-k can emit multiple class rows for one anchor, but it does not expose the full per-anchor class-score matrix. nms=None is chosen here for maximum candidate visibility, with a larger memory footprint.",
            "The Android app ignores mask coefficients/prototypes in this first candidate-retention experiment; box and class scores are retained.",
            "Host CPU smoke tests do not replace vivo X200 Pro memory, latency and detection validation.",
        ],
    }
    (output / "export-report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
    )

    provenance = [
        "BlueStar YOLOE-26n multi-candidate Android experiment v0.0.3",
        f"Official checkpoint: {OFFICIAL_URL}",
        f"Checkpoint SHA-256: {report['checkpoint_sha256']}",
        f"Checkpoint bytes: {report['checkpoint_bytes']}",
        f"Ultralytics: {ultralytics.__version__}",
        "Mode: prompt-free; official built-in 4,585-name vocabulary",
        "Export: ONNX raw one-to-many output (nms=None)",
        "Mobile: multi-label candidates >=0.30; max 5 class hypotheses per anchor",
        "Mobile: same-class NMS IoU=0.70; cross-class grouping IoU>0.50 without cross-class suppression",
        f"ONNX SHA-256: {report['onnx']['sha256']}",
        f"ONNX bytes: {report['onnx']['bytes']}",
        "Conversion only: no training, fine-tuning, pruning, vocabulary changes or quantization.",
    ]
    (output / "MODEL_PROVENANCE.txt").write_text(
        "\n".join(provenance) + "\n", encoding="utf-8"
    )
    print(f"[DONE] {final_model} ({final_model.stat().st_size} bytes)", flush=True)
    print(f"[DONE] class_count={len(names)}", flush=True)
    for name, summary in raw_results.items():
        print(
            f"[RAW] {name}: pred={summary['prediction_shape']} "
            f"proto={summary['prototype_shape']} "
            f"candidates={summary['top5_per_anchor_candidates_ge_0_30']}",
            flush=True,
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
