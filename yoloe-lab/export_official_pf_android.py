#!/usr/bin/env python3
"""Export the untouched official YOLOE-26n prompt-free checkpoint for Android.

Only the serialization/runtime format changes from PyTorch .pt to ONNX.
No training, fine-tuning, pruning, class filtering, vocabulary editing or
quantization is performed. The export selects the same one-to-many + NMS
inference path used by the official default predict() call.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import platform
import shutil
from pathlib import Path
from typing import Any

import onnxruntime as ort
import torch
import ultralytics
from ultralytics import YOLO, YOLOE

OFFICIAL_URL = "https://github.com/ultralytics/assets/releases/download/v8.4.0/yoloe-26n-seg-pf.pt"
MODEL_NAME = "yoloe-26n-seg-pf.pt"
EXPECTED_CLASSES = 4585


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def download(url: str, target: Path) -> None:
    import requests
    target.parent.mkdir(parents=True, exist_ok=True)
    if target.exists() and target.stat().st_size > 0:
        return
    with requests.get(url, stream=True, timeout=(20, 300)) as response:
        response.raise_for_status()
        with target.open("wb") as f:
            for chunk in response.iter_content(1024 * 1024):
                if chunk:
                    f.write(chunk)


def result_summary(result: Any) -> dict[str, Any]:
    rows = []
    if result.boxes is not None:
        for box in result.boxes:
            class_id = int(box.cls.item())
            rows.append({
                "class_id": class_id,
                "name": result.names.get(class_id, str(class_id)),
                "confidence": round(float(box.conf.item()), 6),
                "xyxy": [round(float(v), 3) for v in box.xyxy[0].tolist()],
            })
    rows.sort(key=lambda x: x["confidence"], reverse=True)
    return {"count": len(rows), "detections": rows[:50]}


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
            f"Expected official {EXPECTED_CLASSES}-class prompt-free vocabulary; "
            f"got {len(names) if hasattr(names, '__len__') else type(names)}"
        )

    labels_path = output / "labels.json"
    labels_path.write_text(
        json.dumps({str(k): v for k, v in names.items()}, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )

    # Capture default PyTorch inference outputs before export. No prediction
    # arguments are overridden here: this is the official model.predict() path.
    smoke_images = sorted(smoke_dir.glob("*.jpg"))
    if not smoke_images:
        raise RuntimeError(f"No smoke-test images found in {smoke_dir}")
    source_results = {}
    for image in smoke_images:
        print(f"[PYTORCH DEFAULT] {image.name}", flush=True)
        prediction = model.predict(str(image), verbose=False)[0]
        source_results[image.name] = result_summary(prediction)
        prediction.save(filename=str(output / f"pytorch_{image.stem}.jpg"))

    # Encode the official default prediction path into ONNX. YOLOE-26 PF
    # defaults to the one-to-many head with class-aware NMS. Predict defaults:
    # imgsz=640, conf=0.25, iou=0.7, agnostic_nms=False, max_det=300.
    # nms=True embeds that same one-to-many + NMS path for the mobile runtime.
    print("[EXPORT] official .pt -> ONNX; no weight/architecture changes", flush=True)
    exported = Path(model.export(
        format="onnx",
        imgsz=640,
        dynamic=False,
        simplify=True,
        nms=True,
        conf=0.25,
        iou=0.7,
        agnostic_nms=False,
        max_det=300,
        device="cpu",
    )).resolve()

    final_model = output / "yoloe-26n-seg-pf.onnx"
    if exported != final_model:
        shutil.copy2(exported, final_model)

    # Verify the exported graph can be opened and run by ONNX Runtime on host.
    session = ort.InferenceSession(str(final_model), providers=["CPUExecutionProvider"])
    input_info = session.get_inputs()[0]
    output_info = [
        {"name": item.name, "shape": list(item.shape), "type": item.type}
        for item in session.get_outputs()
    ]
    onnx_model = YOLO(str(final_model))
    onnx_results = {}
    for image in smoke_images:
        print(f"[ONNX CPU] {image.name}", flush=True)
        prediction = onnx_model.predict(str(image), verbose=False)[0]
        onnx_results[image.name] = result_summary(prediction)
        prediction.save(filename=str(output / f"onnx_{image.stem}.jpg"))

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
        "official_default_prediction": {
            "imgsz": 640,
            "conf": 0.25,
            "iou": 0.7,
            "agnostic_nms": False,
            "max_det": 300,
            "head": "one-to-many + class-aware NMS (Ultralytics YOLOE-26 prompt-free default)",
        },
        "export_only_settings": {
            "format": "onnx",
            "nms": True,
            "dynamic": False,
            "simplify": True,
            "device": "cpu",
            "note": "Serialization/runtime conversion only; original checkpoint is not trained, tuned, pruned or quantized.",
        },
        "pytorch_default_smoke_results": source_results,
        "onnx_runtime_smoke_results": onnx_results,
        "notes": [
            "The original official .pt checkpoint is retained unchanged and its SHA-256 is recorded.",
            "The Android app uses the official 4,585-name class vocabulary from that checkpoint.",
            "The Android app displays detection boxes and labels; the segmentation prototype output is retained by the model but masks are not drawn in this first phone test.",
            "Export-time agnostic_nms=False matches the official class-aware default prediction setting.",
            "Host ONNX validation does not replace vivo X200 Pro on-device validation.",
        ],
    }
    (output / "export-report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    provenance = [
        "BlueStar YOLOE-26n prompt-free Android experiment",
        f"Official checkpoint: {OFFICIAL_URL}",
        f"Checkpoint SHA-256: {report['checkpoint_sha256']}",
        f"Checkpoint bytes: {report['checkpoint_bytes']}",
        f"Ultralytics: {ultralytics.__version__}",
        "Mode: prompt-free; built-in 4,585-name vocabulary",
        "Inference defaults: imgsz=640, conf=0.25, iou=0.7, agnostic_nms=False, max_det=300",
        "Head: one-to-many + class-aware NMS (official YOLOE-26 prompt-free prediction default)",
        f"ONNX SHA-256: {report['onnx']['sha256']}",
        f"ONNX bytes: {report['onnx']['bytes']}",
        "Conversion only: no training, fine-tuning, pruning, vocabulary changes or quantization.",
    ]
    (output / "MODEL_PROVENANCE.txt").write_text("\n".join(provenance) + "\n", encoding="utf-8")
    print(f"[DONE] {final_model} ({final_model.stat().st_size} bytes)", flush=True)
    print(f"[DONE] class_count={len(names)}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
