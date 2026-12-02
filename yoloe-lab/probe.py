#!/usr/bin/env python3
"""Host-only YOLOE-26n text/visual prompt probe for BlueStar."""

from __future__ import annotations

import argparse
import gc
import hashlib
import json
import os
import platform
import resource
import sys
import time
from pathlib import Path
from typing import Any

os.environ.setdefault("OMP_NUM_THREADS", "2")
os.environ.setdefault("MKL_NUM_THREADS", "2")
os.environ.setdefault("OPENBLAS_NUM_THREADS", "2")

import numpy as np
import requests
import torch
import ultralytics
from PIL import Image
from ultralytics import YOLOE


WEIGHTS = "yoloe-26n-seg.pt"
ASSETS = [
    {
        "id": "restroom_signs_reference",
        "filename": "Restroom_signs.jpg",
        "url": "https://upload.wikimedia.org/wikipedia/commons/5/5d/Restroom_signs.jpg",
        "source": "https://commons.wikimedia.org/wiki/File:Restroom_signs.jpg",
        "author": "daveynin",
        "license": "CC BY 2.0",
        "expected_sha1": "a7966d541795f944a57380ed7dd942d7fdb01c35",
        "role": "visual_prompt_reference",
    },
    {
        "id": "restroom_signs_target",
        "filename": "Restroom_sgn.jpeg",
        "url": "https://upload.wikimedia.org/wikipedia/commons/c/c1/Restroom_sgn.jpeg",
        "source": "https://commons.wikimedia.org/wiki/File:Restroom_sgn.jpeg",
        "author": "justinoberman",
        "license": "CC BY-SA 2.0",
        "expected_sha1": "618051543b84e20df93b9a101f65bc9eb65ec3d5",
        "role": "text_and_visual_prompt_target",
    },
    {
        "id": "emergency_exit_sign",
        "filename": "Modern_exit_sign.jpg",
        "url": "https://upload.wikimedia.org/wikipedia/commons/9/94/Modern_exit_sign.jpg",
        "source": "https://commons.wikimedia.org/wiki/File:Modern_exit_sign.jpg",
        "author": "Sev6nWiki",
        "license": "CC0 1.0",
        "expected_sha1": None,
        "role": "text_prompt_target",
    },
    {
        "id": "elevator_symbol",
        "filename": "Elevator_Symbol.png",
        "url": "https://upload.wikimedia.org/wikipedia/commons/6/62/Elevator_Symbol.png",
        "source": "https://commons.wikimedia.org/wiki/File:Elevator_Symbol.png",
        "author": "NFord46",
        "license": "CC BY-SA 4.0",
        "expected_sha1": "ed345292d0495df1c6d667c9a0d76b5f1cb85ce6",
        "role": "small_icon_smoke_test_not_field_photo",
    },
]

PROMPTS = {
    "english": [
        "men's restroom sign",
        "women's restroom sign",
        "accessible restroom sign",
        "emergency exit sign",
        "elevator sign",
        "stairs sign",
    ],
    "chinese": [
        "男卫生间标识",
        "女卫生间标识",
        "无障碍卫生间标识",
        "紧急出口标识",
        "电梯标识",
        "楼梯标识",
    ],
}

# The boxes are normalized fractions measured on the Commons reference photo:
# male pictogram at left, female pictogram at right. They are converted to
# source-image pixels after verifying the downloaded image dimensions.
VISUAL_REFERENCE_BOXES_NORM = np.asarray(
    [
        [0.134, 0.219, 0.308, 0.456],
        [0.687, 0.219, 0.863, 0.456],
    ],
    dtype=np.float32,
)
VISUAL_REFERENCE_LABELS = ["male restroom pictogram", "female restroom pictogram"]


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def sha1_file(path: Path) -> str:
    digest = hashlib.sha1()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download_assets(asset_dir: Path) -> dict[str, dict[str, Any]]:
    asset_dir.mkdir(parents=True, exist_ok=True)
    downloaded: dict[str, dict[str, Any]] = {}
    headers = {"User-Agent": "BlueStar-YOLOE-Probe/0.0.1 (research validation)"}

    for item in ASSETS:
        path = asset_dir / item["filename"]
        if not path.exists():
            response = requests.get(item["url"], headers=headers, timeout=90)
            response.raise_for_status()
            path.write_bytes(response.content)

        actual_sha1 = sha1_file(path)
        expected_sha1 = item["expected_sha1"]
        if expected_sha1 and actual_sha1.lower() != expected_sha1.lower():
            raise RuntimeError(
                f"SHA-1 mismatch for {item['filename']}: "
                f"expected {expected_sha1}, got {actual_sha1}"
            )

        with Image.open(path) as image:
            width, height = image.size
            image.verify()

        downloaded[item["id"]] = {
            **item,
            "path": str(path),
            "width": width,
            "height": height,
            "bytes": path.stat().st_size,
            "sha1": actual_sha1,
            "sha256": sha256_file(path),
        }

    return downloaded


def max_rss_mb() -> float:
    # GitHub Actions uses Linux; ru_maxrss is KiB there.
    return round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024.0, 2)


def collect_result(result: Any, output_path: Path) -> dict[str, Any]:
    boxes = []
    if result.boxes is not None and len(result.boxes):
        xyxy = result.boxes.xyxy.detach().cpu().numpy()
        conf = result.boxes.conf.detach().cpu().numpy()
        cls = result.boxes.cls.detach().cpu().numpy().astype(int)
        names = result.names
        for coords, score, class_id in zip(xyxy, conf, cls):
            boxes.append(
                {
                    "class_id": int(class_id),
                    "class_name": str(names.get(int(class_id), class_id)),
                    "confidence": round(float(score), 6),
                    "xyxy": [round(float(v), 2) for v in coords.tolist()],
                }
            )

    mask_count = 0
    if result.masks is not None and result.masks.data is not None:
        mask_count = int(result.masks.data.shape[0])

    rendered = result.plot()
    Image.fromarray(rendered[..., ::-1]).save(output_path, quality=92)

    return {
        "detections": boxes,
        "detection_count": len(boxes),
        "mask_count": mask_count,
        "annotated_image": str(output_path),
    }


def run_text_profile(
    profile_name: str,
    prompts: list[str],
    assets: dict[str, dict[str, Any]],
    output_dir: Path,
) -> dict[str, Any]:
    print(f"[TEXT] loading checkpoint for {profile_name}", flush=True)
    start_load = time.perf_counter()
    model = YOLOE(WEIGHTS)
    load_ms = round((time.perf_counter() - start_load) * 1000, 2)

    start_prompt = time.perf_counter()
    model.set_classes(prompts)
    prompt_ms = round((time.perf_counter() - start_prompt) * 1000, 2)

    results: dict[str, Any] = {}
    # One unreported warm-up on the reference photo keeps cold-start separate.
    warmup_source = assets["restroom_signs_reference"]["path"]
    warmup_start = time.perf_counter()
    model.predict(
        warmup_source,
        imgsz=640,
        conf=0.25,
        device="cpu",
        verbose=False,
        max_det=100,
    )
    warmup_ms = round((time.perf_counter() - warmup_start) * 1000, 2)

    for asset_id, asset in assets.items():
        start = time.perf_counter()
        prediction = model.predict(
            asset["path"],
            imgsz=640,
            conf=0.25,
            device="cpu",
            verbose=False,
            max_det=100,
        )[0]
        elapsed_ms = round((time.perf_counter() - start) * 1000, 2)
        rendered_path = output_dir / f"text_{profile_name}_{asset_id}.jpg"
        payload = collect_result(prediction, rendered_path)
        results[asset_id] = {
            "inference_ms": elapsed_ms,
            **payload,
        }
        print(
            f"[TEXT:{profile_name}] {asset_id}: "
            f"{payload['detection_count']} boxes in {elapsed_ms} ms",
            flush=True,
        )

    del model
    gc.collect()
    return {
        "mode": "text_prompt",
        "profile": profile_name,
        "prompts": prompts,
        "model_load_ms": load_ms,
        "prompt_setup_ms": prompt_ms,
        "warmup_ms": warmup_ms,
        "images": results,
    }


def run_visual_profile(
    assets: dict[str, dict[str, Any]],
    output_dir: Path,
) -> dict[str, Any]:
    reference = assets["restroom_signs_reference"]
    target = assets["restroom_signs_target"]
    width, height = reference["width"], reference["height"]
    boxes = VISUAL_REFERENCE_BOXES_NORM.copy()
    boxes[:, [0, 2]] *= width
    boxes[:, [1, 3]] *= height

    start_load = time.perf_counter()
    model = YOLOE(WEIGHTS)
    load_ms = round((time.perf_counter() - start_load) * 1000, 2)

    prompts = {
        "bboxes": boxes.astype(np.float32),
        "cls": np.asarray([0, 1], dtype=np.int64),
    }

    start = time.perf_counter()
    prediction = model.predict(
        target["path"],
        refer_image=reference["path"],
        visual_prompts=prompts,
        imgsz=640,
        conf=0.05,
        device="cpu",
        verbose=False,
        max_det=100,
    )[0]
    elapsed_ms = round((time.perf_counter() - start) * 1000, 2)

    rendered_path = output_dir / "visual_restroom_reference_to_target.jpg"
    payload = collect_result(prediction, rendered_path)
    mapped = {
        "object0": VISUAL_REFERENCE_LABELS[0],
        "object1": VISUAL_REFERENCE_LABELS[1],
    }
    for detection in payload["detections"]:
        detection["mapped_prompt_label"] = mapped.get(
            detection["class_name"], detection["class_name"]
        )

    del model
    gc.collect()
    return {
        "mode": "visual_prompt",
        "reference_image": reference["id"],
        "target_image": target["id"],
        "reference_boxes_xyxy": boxes.round(2).tolist(),
        "reference_prompt_labels": VISUAL_REFERENCE_LABELS,
        "model_load_ms": load_ms,
        "inference_ms": elapsed_ms,
        **payload,
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=Path("yoloe-lab/out"))
    args = parser.parse_args()
    output_dir = args.output.resolve()
    asset_dir = output_dir / "source_images"
    output_dir.mkdir(parents=True, exist_ok=True)

    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)

    print("[SETUP] downloading public sign samples", flush=True)
    assets = download_assets(asset_dir)

    weight_path = Path(WEIGHTS)
    report: dict[str, Any] = {
        "probe": "BlueStar YOLOE-26n host probe v0.0.1",
        "checkpoint": WEIGHTS,
        "environment": {
            "python": sys.version,
            "platform": platform.platform(),
            "machine": platform.machine(),
            "cpu_count": os.cpu_count(),
            "torch": torch.__version__,
            "ultralytics": ultralytics.__version__,
            "device": "cpu",
            "torch_threads": torch.get_num_threads(),
        },
        "assets": {
            key: {k: v for k, v in value.items() if k != "path"}
            for key, value in assets.items()
        },
        "notes": [
            "Host CPU measurements are not vivo X200 Pro measurements.",
            "This small public-image set is a capability smoke test, not a benchmark.",
            "No detection is a valid recorded outcome; the probe does not invent a pass.",
        ],
        "text_profiles": [],
        "visual_profile": None,
    }

    try:
        print("[MODEL] running English text prompt profile", flush=True)
        report["text_profiles"].append(
            run_text_profile("english", PROMPTS["english"], assets, output_dir)
        )
        print("[MODEL] running Chinese text prompt profile", flush=True)
        report["text_profiles"].append(
            run_text_profile("chinese", PROMPTS["chinese"], assets, output_dir)
        )
        print("[MODEL] running visual-example prompt profile", flush=True)
        report["visual_profile"] = run_visual_profile(assets, output_dir)

        # The Ultralytics checkpoint is downloaded on first construction.
        if weight_path.exists():
            report["checkpoint_bytes"] = weight_path.stat().st_size
            report["checkpoint_sha256"] = sha256_file(weight_path)
        report["peak_process_rss_mb"] = max_rss_mb()
        report["status"] = "completed"
    except Exception as exc:
        report["status"] = "failed"
        report["error"] = repr(exc)
        report["traceback"] = __import__("traceback").format_exc()
        report["peak_process_rss_mb"] = max_rss_mb()
        (output_dir / "report.json").write_text(
            json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
        )
        raise

    report_path = output_dir / "report.json"
    report_path.write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(f"[DONE] report={report_path}", flush=True)
    print(f"[DONE] peak_process_rss_mb={report['peak_process_rss_mb']}", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
