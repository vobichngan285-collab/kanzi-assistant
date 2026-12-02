#!/usr/bin/env python3
"""Export a fixed YOLOE restroom visual-prompt profile for Android validation."""

from __future__ import annotations

import argparse
import json
import shutil
import time
from pathlib import Path
from typing import Any

import numpy as np
import torch
from ultralytics import YOLO, YOLOE
from ultralytics.models.yolo.yoloe.predict import YOLOEVPSegPredictor

from probe import (
    VISUAL_REFERENCE_LABELS as VISUAL_PROMPT_LABELS,
    VISUAL_REFERENCE_BOXES_NORM,
    class_agnostic_nms,
    collect_result,
    create_synthetic_assets,
    sha256_file,
)

WEIGHTS = "yoloe-26n-seg.pt"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=Path("yoloe-lab/out/android"))
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    assets = create_synthetic_assets(output / "source_images")

    reference = assets["restroom_signs_reference"]
    target = assets["restroom_signs_target"]
    boxes = VISUAL_REFERENCE_BOXES_NORM.copy()
    boxes[:, [0, 2]] *= reference["width"]
    boxes[:, [1, 3]] *= reference["height"]
    prompts = {
        "bboxes": boxes.astype(np.float32),
        "cls": np.asarray([0, 1], dtype=np.int64),
    }

    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)
    report: dict[str, Any] = {
        "probe": "BlueStar YOLOE-26n Android export validation v0.0.1",
        "source_checkpoint": WEIGHTS,
        "prompt_labels": VISUAL_PROMPT_LABELS,
        "reference_boxes_xyxy": boxes.round(2).tolist(),
        "target_image": target["filename"],
        "export_format": "ONNX",
        "export_task": "detection-only model with baked visual prompt embeddings",
        "notes": [
            "The exported model has a fixed male/female restroom visual-prompt profile.",
            "It cannot accept arbitrary new visual prompts at runtime.",
            "Host CPU validation is not a vivo X200 Pro measurement.",
        ],
    }

    try:
        # First configure the visual prompt profile on the official segmentation
        # checkpoint and save its embeddings for the matching detection model.
        prompt_model = YOLOE(WEIGHTS)
        start = time.perf_counter()
        prompt_result = prompt_model.predict(
            target["path"],
            refer_image=reference["path"],
            visual_prompts=prompts,
            predictor=YOLOEVPSegPredictor,
            imgsz=640,
            conf=0.25,
            device="cpu",
            verbose=False,
            max_det=100,
        )[0]
        report["visual_prompt_setup_inference_ms"] = round(
            (time.perf_counter() - start) * 1000, 2
        )
        prompt_payload = collect_result(prompt_result, output / "pytorch_prompt_profile.jpg")
        report["pytorch_reference_result"] = prompt_payload
        report["pytorch_filtered_detections"] = class_agnostic_nms(
            prompt_payload["detections"], 0.5
        )

        # Ultralytics 8.4.0 has no public save/load_prompt_embeddings helpers.
        # The configured visual embeddings are stored on the underlying YOLOE model
        # as .pe, so persist them explicitly and restore them with set_classes().
        visual_embeddings = prompt_model.model.pe.detach().cpu().numpy()
        profile_path = output / "restroom_visual_prompt_profile.npz"
        np.savez(
            profile_path,
            names=np.asarray(VISUAL_PROMPT_LABELS),
            embeddings=visual_embeddings,
        )
        report["prompt_profile"] = {
            "file": profile_path.name,
            "bytes": profile_path.stat().st_size,
            "sha256": sha256_file(profile_path),
            "embedding_shape": list(visual_embeddings.shape),
        }
        del prompt_model

        # Remove the segmentation/mask head to reduce mobile runtime cost.
        detect_model = YOLOE("yoloe-26n.yaml").load(WEIGHTS)
        profile = np.load(profile_path, allow_pickle=False)
        names = profile["names"].astype(str).tolist()
        embeddings = torch.from_numpy(profile["embeddings"])
        detect_model.model.set_classes(names, embeddings)
        detect_model.model.names = names
        export_start = time.perf_counter()
        exported_path = Path(
            detect_model.export(
                format="onnx",
                imgsz=640,
                dynamic=False,
                simplify=True,
                opset=17,
                nms=True,
                device="cpu",
            )
        )
        report["export_ms"] = round((time.perf_counter() - export_start) * 1000, 2)
        del detect_model

        final_model_path = output / "yoloe-26n-restroom-visual.onnx"
        if exported_path.resolve() != final_model_path.resolve():
            shutil.copy2(exported_path, final_model_path)
        report["onnx_model"] = {
            "file": final_model_path.name,
            "bytes": final_model_path.stat().st_size,
            "sha256": sha256_file(final_model_path),
        }

        # Load through Ultralytics' ONNX backend, which exercises ONNX Runtime
        # on the host before the asset is considered suitable for Android work.
        onnx_model = YOLO(str(final_model_path))
        onnx_start = time.perf_counter()
        onnx_result = onnx_model.predict(
            target["path"],
            imgsz=640,
            conf=0.25,
            agnostic_nms=True,
            device="cpu",
            verbose=False,
            max_det=100,
        )[0]
        report["onnx_inference_ms"] = round(
            (time.perf_counter() - onnx_start) * 1000, 2
        )
        report["onnx_result"] = collect_result(
            onnx_result, output / "onnx_restroom_visual_result.jpg"
        )
        report["onnx_filtered_detections"] = class_agnostic_nms(
            report["onnx_result"]["detections"], 0.5
        )
        report["onnx_backend"] = "ONNX Runtime CPU via Ultralytics"
        report["status"] = "completed"
    except Exception as exc:
        report["status"] = "failed"
        report["error"] = repr(exc)
        report["traceback"] = __import__("traceback").format_exc()
        (output / "android-export-report.json").write_text(
            json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
        )
        raise

    (output / "android-export-report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(f"[DONE] report={output / 'android-export-report.json'}", flush=True)
    print(f"[DONE] onnx={final_model_path} bytes={final_model_path.stat().st_size}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
