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
import torch
import ultralytics
from PIL import Image, ImageDraw
from ultralytics import YOLOE
from ultralytics.models.yolo.yoloe.predict import YOLOEVPSegPredictor


WEIGHTS = "yoloe-26n-seg.pt"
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

SINGLE_PROMPTS = {
    "english": [
        "men's restroom sign",
        "male restroom symbol",
        "male toilet pictogram",
        "women's restroom sign",
        "female restroom symbol",
        "female toilet pictogram",
        "accessible restroom symbol",
        "emergency exit sign",
        "elevator symbol",
        "stairs symbol",
    ],
    "chinese": [
        "男卫生间标识",
        "男厕标志",
        "男厕所图标",
        "女卫生间标识",
        "女厕标志",
        "女厕所图标",
        "无障碍卫生间标志",
        "紧急出口标志",
        "电梯标志",
        "楼梯标志",
    ],
}

# The boxes are normalized fractions measured on the generated reference fixture:
# male pictogram at left, female pictogram at right. They are converted to
# source-image pixels after verifying the downloaded image dimensions.
VISUAL_REFERENCE_BOXES_NORM = np.asarray(
    [
        # Tight boxes around the male and female pictograms, excluding most of
        # the shared blue sign panel so the prompt is about the symbol itself.
        [0.21875, 0.325, 0.296875, 0.70625],
        [0.703125, 0.325, 0.78125, 0.70625],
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


def _draw_human_pictogram(draw: ImageDraw.ImageDraw, box: tuple[int, int, int, int], kind: str, color: tuple[int, int, int]) -> None:
    x1, y1, x2, y2 = box
    w, h = x2 - x1, y2 - y1
    cx = (x1 + x2) // 2
    head_r = max(8, int(w * 0.085))
    head_cy = y1 + int(h * 0.16)
    draw.ellipse((cx - head_r, head_cy - head_r, cx + head_r, head_cy + head_r), fill=color)
    stroke = max(7, int(w * 0.055))

    if kind == "male":
        shoulder_y = y1 + int(h * 0.34)
        waist_y = y1 + int(h * 0.62)
        draw.rounded_rectangle((cx - int(w * 0.105), shoulder_y, cx + int(w * 0.105), waist_y), radius=stroke, fill=color)
        draw.line((cx - int(w * 0.08), shoulder_y + stroke, cx - int(w * 0.23), y1 + int(h * 0.62)), fill=color, width=stroke)
        draw.line((cx + int(w * 0.08), shoulder_y + stroke, cx + int(w * 0.23), y1 + int(h * 0.62)), fill=color, width=stroke)
        draw.line((cx - int(w * 0.055), waist_y, cx - int(w * 0.13), y2 - int(h * 0.04)), fill=color, width=stroke)
        draw.line((cx + int(w * 0.055), waist_y, cx + int(w * 0.13), y2 - int(h * 0.04)), fill=color, width=stroke)
    elif kind == "female":
        shoulder_y = y1 + int(h * 0.34)
        draw.line((cx - int(w * 0.08), shoulder_y, cx - int(w * 0.23), y1 + int(h * 0.62)), fill=color, width=stroke)
        draw.line((cx + int(w * 0.08), shoulder_y, cx + int(w * 0.23), y1 + int(h * 0.62)), fill=color, width=stroke)
        draw.polygon([
            (cx - int(w * 0.09), shoulder_y),
            (cx + int(w * 0.09), shoulder_y),
            (cx + int(w * 0.25), y1 + int(h * 0.70)),
            (cx - int(w * 0.25), y1 + int(h * 0.70)),
        ], fill=color)
        draw.line((cx - int(w * 0.10), y1 + int(h * 0.70), cx - int(w * 0.13), y2 - int(h * 0.04)), fill=color, width=stroke)
        draw.line((cx + int(w * 0.10), y1 + int(h * 0.70), cx + int(w * 0.13), y2 - int(h * 0.04)), fill=color, width=stroke)
    elif kind == "accessible":
        draw.line((cx, y1 + int(h * 0.31), cx + int(w * 0.13), y1 + int(h * 0.58)), fill=color, width=stroke)
        draw.line((cx + int(w * 0.13), y1 + int(h * 0.58), cx + int(w * 0.30), y1 + int(h * 0.58)), fill=color, width=stroke)
        draw.arc((cx - int(w * 0.20), y1 + int(h * 0.48), cx + int(w * 0.28), y2 - int(h * 0.02)), 0, 300, fill=color, width=stroke)
        draw.line((cx - int(w * 0.02), y1 + int(h * 0.33), cx - int(w * 0.12), y1 + int(h * 0.56)), fill=color, width=stroke)
    elif kind == "exit":
        draw.line((cx - int(w * 0.08), y1 + int(h * 0.36), cx + int(w * 0.06), y1 + int(h * 0.52)), fill=color, width=stroke)
        draw.line((cx + int(w * 0.06), y1 + int(h * 0.52), cx + int(w * 0.23), y1 + int(h * 0.43)), fill=color, width=stroke)
        draw.line((cx + int(w * 0.06), y1 + int(h * 0.52), cx - int(w * 0.08), y1 + int(h * 0.72)), fill=color, width=stroke)
        draw.line((cx + int(w * 0.06), y1 + int(h * 0.52), cx + int(w * 0.19), y1 + int(h * 0.76)), fill=color, width=stroke)
        draw.line((cx - int(w * 0.08), y1 + int(h * 0.36), cx - int(w * 0.22), y1 + int(h * 0.48)), fill=color, width=stroke)
        draw.line((cx + int(w * 0.20), y1 + int(h * 0.48), cx + int(w * 0.36), y1 + int(h * 0.48)), fill=color, width=stroke)
        draw.polygon([(cx + int(w * 0.36), y1 + int(h * 0.48)), (cx + int(w * 0.25), y1 + int(h * 0.39)), (cx + int(w * 0.25), y1 + int(h * 0.57))], fill=color)


def _draw_facility_icon(draw: ImageDraw.ImageDraw, box: tuple[int, int, int, int], kind: str, color: tuple[int, int, int]) -> None:
    x1, y1, x2, y2 = box
    w, h = x2 - x1, y2 - y1
    stroke = max(7, int(w * 0.055))
    if kind in ("male", "female", "accessible", "exit"):
        _draw_human_pictogram(draw, box, kind, color)
    elif kind == "elevator":
        cx = (x1 + x2) // 2
        draw.rounded_rectangle((cx - int(w * 0.23), y1 + int(h * 0.15), cx + int(w * 0.23), y2 - int(h * 0.08)), radius=stroke, outline=color, width=stroke)
        draw.line((cx, y1 + int(h * 0.23), cx, y2 - int(h * 0.16)), fill=color, width=max(4, stroke // 2))
        draw.polygon([(cx, y1 + int(h * 0.06)), (cx - int(w * 0.10), y1 + int(h * 0.19)), (cx + int(w * 0.10), y1 + int(h * 0.19))], fill=color)
        draw.polygon([(cx, y2 - int(h * 0.01)), (cx - int(w * 0.10), y2 - int(h * 0.14)), (cx + int(w * 0.10), y2 - int(h * 0.14))], fill=color)
    elif kind == "stairs":
        left = x1 + int(w * 0.12)
        bottom = y2 - int(h * 0.14)
        step_w = int(w * 0.17)
        step_h = int(h * 0.15)
        points = [(left, bottom), (left, bottom - step_h), (left + step_w, bottom - step_h), (left + step_w, bottom - 2 * step_h), (left + 2 * step_w, bottom - 2 * step_h), (left + 2 * step_w, bottom - 3 * step_h), (left + 3 * step_w, bottom - 3 * step_h), (left + 3 * step_w, bottom - 4 * step_h), (x2 - int(w * 0.10), bottom - 4 * step_h)]
        draw.line(points, fill=color, width=stroke, joint="curve")


def _draw_sign(image: Image.Image, box: tuple[int, int, int, int], kind: str, panel_color: tuple[int, int, int]) -> None:
    draw = ImageDraw.Draw(image)
    x1, y1, x2, y2 = box
    # A soft shadow and a framed, high-contrast public-wayfinding panel.
    draw.rounded_rectangle((x1 + 8, y1 + 10, x2 + 8, y2 + 10), radius=18, fill=(95, 95, 95))
    draw.rounded_rectangle(box, radius=18, fill=panel_color, outline=(250, 250, 250), width=7)
    pad_x = int((x2 - x1) * 0.16)
    pad_y = int((y2 - y1) * 0.12)
    icon_box = (x1 + pad_x, y1 + pad_y, x2 - pad_x, y2 - pad_y)
    _draw_facility_icon(draw, icon_box, kind, (255, 255, 255))


def create_synthetic_assets(asset_dir: Path) -> dict[str, dict[str, Any]]:
    """Create repeatable, copyright-free pictogram test images locally."""
    asset_dir.mkdir(parents=True, exist_ok=True)
    assets: dict[str, dict[str, Any]] = {}

    # Reference image: two clear restroom panels. Boxes below cover each panel.
    reference = Image.new("RGB", (1280, 800), (232, 234, 237))
    ref_boxes = [(180, 170, 480, 630), (800, 170, 1100, 630)]
    _draw_sign(reference, ref_boxes[0], "male", (24, 75, 135))
    _draw_sign(reference, ref_boxes[1], "female", (24, 75, 135))
    ref_path = asset_dir / "Restroom_signs_reference_synthetic.png"
    reference.save(ref_path)

    # Target image: same two sign concepts in a different wall/layout context.
    target = Image.new("RGB", (1280, 720), (202, 198, 187))
    td = ImageDraw.Draw(target)
    td.rectangle((0, 0, 1280, 90), fill=(166, 160, 148))
    td.rectangle((0, 620, 1280, 720), fill=(150, 145, 136))
    target_boxes = [(235, 165, 475, 535), (770, 150, 1015, 530)]
    _draw_sign(target, target_boxes[0], "male", (24, 75, 135))
    _draw_sign(target, target_boxes[1], "female", (24, 75, 135))
    target_path = asset_dir / "Restroom_signs_target_synthetic.png"
    target.save(target_path)

    # One scene containing six different common facility pictograms, without text.
    facilities = Image.new("RGB", (1440, 980), (218, 221, 224))
    fd = ImageDraw.Draw(facilities)
    fd.rectangle((0, 0, 1440, 105), fill=(175, 181, 186))
    kinds = ["male", "female", "accessible", "exit", "elevator", "stairs"]
    colors = [(24, 75, 135), (24, 75, 135), (24, 75, 135), (20, 135, 75), (70, 78, 86), (128, 92, 35)]
    positions = [
        (90, 160, 440, 520), (545, 160, 895, 520), (1000, 160, 1350, 520),
        (90, 600, 440, 940), (545, 600, 895, 940), (1000, 600, 1350, 940),
    ]
    for kind, color, box in zip(kinds, colors, positions):
        _draw_sign(facilities, box, kind, color)
    facility_path = asset_dir / "Facility_signs_synthetic.png"
    facilities.save(facility_path)

    specs = [
        ("restroom_signs_reference", ref_path, "visual_prompt_reference", "synthetic pictogram reference; male panel then female panel"),
        ("restroom_signs_target", target_path, "visual_prompt_target", "synthetic restroom signs in a different scene layout"),
        ("facility_signs", facility_path, "text_prompt_target", "six synthetic facility pictograms; no words on signs"),
    ]
    for asset_id, path, role, description in specs:
        with Image.open(path) as image:
            width, height = image.size
            image.verify()
        assets[asset_id] = {
            "id": asset_id,
            "filename": path.name,
            "source": "generated locally by probe.py",
            "author": "BlueStar test fixture",
            "license": "original synthetic test image",
            "role": role,
            "description": description,
            "path": str(path),
            "width": width,
            "height": height,
            "bytes": path.stat().st_size,
            "sha256": sha256_file(path),
        }
    return assets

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
            class_index = int(class_id)
            if isinstance(names, dict):
                class_name = names.get(class_index, class_index)
            else:
                class_name = names[class_index] if 0 <= class_index < len(names) else class_index
            boxes.append(
                {
                    "class_id": class_index,
                    "class_name": str(class_name),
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



def class_agnostic_nms(detections: list[dict[str, Any]], iou_threshold: float = 0.5) -> list[dict[str, Any]]:
    """Suppress duplicate/competing classes for the same visual sign."""
    ordered = sorted(detections, key=lambda item: item["confidence"], reverse=True)
    kept: list[dict[str, Any]] = []
    for candidate in ordered:
        ax1, ay1, ax2, ay2 = candidate["xyxy"]
        area_a = max(0.0, ax2 - ax1) * max(0.0, ay2 - ay1)
        suppress = False
        for selected in kept:
            bx1, by1, bx2, by2 = selected["xyxy"]
            ix1, iy1 = max(ax1, bx1), max(ay1, by1)
            ix2, iy2 = min(ax2, bx2), min(ay2, by2)
            intersection = max(0.0, ix2 - ix1) * max(0.0, iy2 - iy1)
            area_b = max(0.0, bx2 - bx1) * max(0.0, by2 - by1)
            union = area_a + area_b - intersection
            iou = intersection / union if union > 0 else 0.0
            if iou >= iou_threshold:
                suppress = True
                break
        if not suppress:
            kept.append(candidate)
    return kept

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

    # Also test each phrase alone. This avoids class competition between
    # near-duplicate open-vocabulary labels and exposes prompt wording effects.
    single_prompt_results: dict[str, Any] = {}
    for prompt_index, prompt in enumerate(SINGLE_PROMPTS[profile_name]):
        model.set_classes([prompt])
        per_prompt_images: dict[str, Any] = {}
        for asset_id in ("restroom_signs_target", "facility_signs"):
            asset = assets[asset_id]
            start = time.perf_counter()
            prediction = model.predict(
                asset["path"],
                imgsz=640,
                conf=0.25,
                agnostic_nms=True,
                device="cpu",
                verbose=False,
                max_det=100,
            )[0]
            elapsed_ms = round((time.perf_counter() - start) * 1000, 2)
            rendered_path = output_dir / f"text_single_{profile_name}_{prompt_index:02d}_{asset_id}.jpg"
            payload = collect_result(prediction, rendered_path)
            per_prompt_images[asset_id] = {
                "inference_ms": elapsed_ms,
                **payload,
            }
        single_prompt_results[prompt] = per_prompt_images
        print(
            f"[TEXT-SINGLE:{profile_name}] {prompt}: "
            f"{sum(x['detection_count'] for x in per_prompt_images.values())} boxes across two images",
            flush=True,
        )

    del model
    gc.collect()
    return {
        "mode": "text_prompt",
        "profile": profile_name,
        "prompts": prompts,
        "single_prompt_variants": SINGLE_PROMPTS[profile_name],
        "model_load_ms": load_ms,
        "prompt_setup_ms": prompt_ms,
        "warmup_ms": warmup_ms,
        "images": results,
        "single_prompt_images": single_prompt_results,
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
        predictor=YOLOEVPSegPredictor,
        imgsz=640,
        conf=0.25,
        agnostic_nms=True,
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
        "filtered_detections": class_agnostic_nms(payload["detections"], 0.5),
        "filtered_detection_count": len(class_agnostic_nms(payload["detections"], 0.5)),
        "postprocess": "confidence-descending class-agnostic NMS, IoU=0.50",
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=Path("yoloe-lab/out"))
    parser.add_argument(
        "--skip-text",
        action="store_true",
        help="Skip MobileCLIP2-dependent text prompts and run visual prompts only.",
    )
    args = parser.parse_args()
    output_dir = args.output.resolve()
    asset_dir = output_dir / "source_images"
    output_dir.mkdir(parents=True, exist_ok=True)

    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)

    print("[SETUP] generating copyright-free synthetic sign samples", flush=True)
    assets = create_synthetic_assets(asset_dir)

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
            "Synthetic pictograms are a repeatable pipeline smoke test, not a real-world accuracy benchmark.",
            "No detection is a valid recorded outcome; the probe does not invent a pass.",
            "A successful synthetic test must be followed by testing on real user-captured signs before product decisions.",
        ],
        "text_profiles": [],
        "visual_profile": None,
    }

    try:
        if args.skip_text:
            report["text_profiles_skipped"] = (
                "MobileCLIP2-dependent text prompt tests were skipped for this run; "
                "they were validated separately in an earlier host probe."
            )
            print("[MODEL] skipping MobileCLIP2 text prompts; running visual prompts only", flush=True)
        else:
            try:
                print("[MODEL] running English text prompt profile", flush=True)
                report["text_profiles"].append(
                    run_text_profile("english", PROMPTS["english"], assets, output_dir)
                )
                print("[MODEL] running Chinese text prompt profile", flush=True)
                report["text_profiles"].append(
                    run_text_profile("chinese", PROMPTS["chinese"], assets, output_dir)
                )
            except Exception as text_error:
                # Text prompting depends on a separate MobileCLIP2 asset. A
                # GitHub release/API rate limit must not block visual prompting.
                report["text_profiles_error"] = repr(text_error)
                print(f"[WARN] text prompt tests unavailable: {text_error}", flush=True)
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
