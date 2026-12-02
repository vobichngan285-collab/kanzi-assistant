#!/usr/bin/env python3
"""BlueStar Mixue storefront benchmark: YOLOE-26n text vs visual prompts.

This is a host-CPU research benchmark, not an Android deployment test.
All source photographs are from Wikimedia Commons under CC BY 4.0.
"""

from __future__ import annotations

import argparse
import gc
import json
import platform
import resource
import time
from pathlib import Path
from typing import Any

import numpy as np
import torch
import ultralytics
from ultralytics import YOLOE
from ultralytics.models.yolo.yoloe.predict import YOLOEVPSegPredictor

import real_world_benchmark as lab
from probe import WEIGHTS, class_agnostic_nms, collect_result


PROMPTS = [
    "蜜雪冰城招牌",
    "蜜雪冰城门头",
    "蜜雪冰城店铺招牌",
    "蜜雪冰城标志",
    "蜜雪冰城",
    "蜜雪冰城店面",
    "蜜雪冰城红色招牌",
    "雪王标志",
    "雪王门头",
    "红色奶茶店招牌",
    "奶茶店招牌",
    "饮品店门头",
    "冰淇淋店招牌",
    "店铺招牌",
    "Mixue storefront sign",
    "Mixue Bingcheng sign",
    "Mixue Ice Cream & Tea sign",
    "Mixue logo on storefront",
    "red bubble tea shop sign",
    "red storefront sign with Chinese characters",
]

# Approximate manually marked boxes around the Mixue storefront sign.
# Coordinates are normalized to the original source image. They are pilot
# annotations for hit-ranking, not audited ground truth for an mAP claim.
ASSETS: dict[str, dict[str, Any]] = {
    "mixue_front_day": {
        "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/da/Mixue_Ice_Cream_%26_Tea_shop_in_Changsha_20250505.jpg/1280px-Mixue_Ice_Cream_%26_Tea_shop_in_Changsha_20250505.jpg",
        "description": "Front-facing street-level Mixue storefront with large red sign",
        "author": "Huangdan2060",
        "source_page": "https://commons.wikimedia.org/wiki/File:Mixue_Ice_Cream_%26_Tea_shop_in_Changsha_20250505.jpg",
        "license": "CC BY 4.0",
        "license_url": "https://creativecommons.org/licenses/by/4.0/",
        "expected_target": True,
        "gt_box_norm": [0.15, 0.16, 0.75, 0.39],
    },
    "mixue_mall_front": {
        "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/0/09/Mixue_Ice_Cream_%26_Tea_20250403A.jpg/1280px-Mixue_Ice_Cream_%26_Tea_20250403A.jpg",
        "description": "Mixue storefront sign inside a busy shopping mall, with people and adjacent shop",
        "author": "Huangdan2060",
        "source_page": "https://commons.wikimedia.org/wiki/File:Mixue_Ice_Cream_%26_Tea_20250403A.jpg",
        "license": "CC BY 4.0",
        "license_url": "https://creativecommons.org/licenses/by/4.0/",
        "expected_target": True,
        "gt_box_norm": [0.29, 0.30, 0.77, 0.43],
    },
    "mixue_street_front": {
        "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/3/3a/Mixue_Ice_Cream_%26_Tea_shop_in_Changsha_20250314.jpg/1280px-Mixue_Ice_Cream_%26_Tea_shop_in_Changsha_20250314.jpg",
        "description": "Street-facing Mixue storefront with large red sign and neighboring businesses",
        "author": "Huangdan2060",
        "source_page": "https://commons.wikimedia.org/wiki/File:Mixue_Ice_Cream_%26_Tea_shop_in_Changsha_20250314.jpg",
        "license": "CC BY 4.0",
        "license_url": "https://creativecommons.org/licenses/by/4.0/",
        "expected_target": True,
        "gt_box_norm": [0.19, 0.13, 0.80, 0.41],
    },
    "mixue_corner_store": {
        "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/a/a0/Mixue_Ice_Cream_%26_Tea_store_in_Changsha_20250418.jpg/1280px-Mixue_Ice_Cream_%26_Tea_store_in_Changsha_20250418.jpg",
        "description": "Corner storefront with Mixue branding on two visible faces and neighboring shop signs",
        "author": "Huangdan2060",
        "source_page": "https://commons.wikimedia.org/wiki/File:Mixue_Ice_Cream_%26_Tea_store_in_Changsha_20250418.jpg",
        "license": "CC BY 4.0",
        "license_url": "https://creativecommons.org/licenses/by/4.0/",
        "expected_target": True,
        "gt_box_norm": [0.28, 0.28, 0.94, 0.68],
    },
    "mixue_distant_competitors": {
        "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/d/d5/Mixue_Ice_Cream_%26_Tea%2C_Goodme_Bubble_Tea_in_Changsha_20250218.jpg/1280px-Mixue_Ice_Cream_%26_Tea%2C_Goodme_Bubble_Tea_in_Changsha_20250218.jpg",
        "description": "Distant Mixue storefront among several neighboring retail signs, including a competing tea shop",
        "author": "Huangdan2060",
        "source_page": "https://commons.wikimedia.org/wiki/File:Mixue_Ice_Cream_%26_Tea,_Goodme_Bubble_Tea_in_Changsha_20250218.jpg",
        "license": "CC BY 4.0",
        "license_url": "https://creativecommons.org/licenses/by/4.0/",
        "expected_target": True,
        "gt_box_norm": [0.70, 0.43, 0.84, 0.60],
    },
}


def download_assets(output: Path) -> dict[str, dict[str, Any]]:
    source_dir = output / "source_images"
    source_dir.mkdir(parents=True, exist_ok=True)
    assets: dict[str, dict[str, Any]] = {}

    for asset_id, meta in ASSETS.items():
        path = source_dir / f"{asset_id}.jpg"
        if not path.exists() or path.stat().st_size == 0:
            last_error = None
            for attempt in range(5):
                try:
                    response = lab.requests.get(
                        meta["url"], headers=lab.HEADERS, timeout=(15, 90)
                    )
                    response.raise_for_status()
                    path.write_bytes(response.content)
                    last_error = None
                    break
                except lab.requests.RequestException as exc:
                    last_error = exc
                    delay = min(2 ** (attempt + 1), 30)
                    print(
                        f"[DATA] {asset_id}: {exc}; retry {attempt + 1}/5 after {delay}s",
                        flush=True,
                    )
                    time.sleep(delay)
            if last_error is not None:
                raise last_error

        with lab.Image.open(path) as image:
            image.verify()
        with lab.Image.open(path) as image:
            width, height = image.size

        assets[asset_id] = {
            **meta,
            "id": asset_id,
            "filename": path.name,
            "path": str(path),
            "width": width,
            "height": height,
            "bytes": path.stat().st_size,
            "sha256": lab.sha256_file(path),
        }
        print(f"[DATA] {asset_id}: {width}x{height}", flush=True)
        time.sleep(2.0)

    # A negative-only crop from the mixed retail-row photo excludes the
    # Mixue storefront at the far right and retains competing shop signs.
    source = assets["mixue_distant_competitors"]
    negative_path = source_dir / "competitor_only_negative.jpg"
    with lab.Image.open(source["path"]) as image:
        width, height = image.size
        crop = image.crop((0, 0, int(width * 0.68), height))
        crop.save(negative_path, quality=95)
        crop_width, crop_height = crop.size

    assets["competitor_only_negative"] = {
        "id": "competitor_only_negative",
        "description": (
            "Negative crop from the left 68% of the mixed retail-row photo; "
            "contains neighboring businesses but excludes the Mixue sign on the right"
        ),
        "source_asset": "mixue_distant_competitors",
        "crop_norm": [0.0, 0.0, 0.68, 1.0],
        "author": source["author"],
        "source_page": source["source_page"],
        "license": source["license"],
        "license_url": source["license_url"],
        "expected_target": False,
        "gt_box_norm": None,
        "filename": negative_path.name,
        "path": str(negative_path),
        "width": crop_width,
        "height": crop_height,
        "bytes": negative_path.stat().st_size,
        "sha256": lab.sha256_file(negative_path),
    }

    attribution = [
        "Wikimedia Commons image attribution (all source photographs CC BY 4.0)",
        "Author: Huangdan2060",
        "License: https://creativecommons.org/licenses/by/4.0/",
        "",
    ]
    for asset_id, asset in assets.items():
        if asset.get("source_page"):
            attribution.append(f"{asset_id}: {asset['source_page']}")
    attribution.extend(
        [
            "",
            "The competitor_only_negative image is a crop derived from",
            "mixue_distant_competitors; the crop excludes the Mixue storefront.",
            "All images are used as research benchmark inputs; model annotations",
            "are derivative visualizations and do not imply endorsement by the author.",
        ]
    )
    (output / "ATTRIBUTION.txt").write_text(
        "\n".join(attribution) + "\n", encoding="utf-8"
    )
    return assets


def norm_box_to_pixels(box: list[float], width: int, height: int) -> list[float]:
    return [
        box[0] * width,
        box[1] * height,
        box[2] * width,
        box[3] * height,
    ]


def box_iou(a: list[float], b: list[float]) -> float:
    ax1, ay1, ax2, ay2 = a
    bx1, by1, bx2, by2 = b
    ix1, iy1 = max(ax1, bx1), max(ay1, by1)
    ix2, iy2 = min(ax2, bx2), min(ay2, by2)
    intersection = max(0.0, ix2 - ix1) * max(0.0, iy2 - iy1)
    area_a = max(0.0, ax2 - ax1) * max(0.0, ay2 - ay1)
    area_b = max(0.0, bx2 - bx1) * max(0.0, by2 - by1)
    union = area_a + area_b - intersection
    return intersection / union if union > 0 else 0.0


def summarize_detections(
    detections: list[dict[str, Any]], asset: dict[str, Any]
) -> dict[str, Any]:
    thresholds = (0.05, 0.10, 0.20, 0.30, 0.50)
    counts = {
        str(threshold): sum(
            detection["confidence"] >= threshold for detection in detections
        )
        for threshold in thresholds
    }
    best = None
    gt_norm = asset.get("gt_box_norm")
    if gt_norm is not None:
        gt = norm_box_to_pixels(gt_norm, asset["width"], asset["height"])
        scored = [
            {
                **detection,
                "iou_to_approx_gt": round(box_iou(detection["xyxy"], gt), 4),
            }
            for detection in detections
        ]
        best = max(
            scored,
            key=lambda item: (item["iou_to_approx_gt"], item["confidence"]),
            default=None,
        )
    return {
        "detection_count": len(detections),
        "max_confidence": max(
            (detection["confidence"] for detection in detections), default=0.0
        ),
        "counts_at_thresholds": counts,
        "best_match_to_approx_gt": best,
        "hit_iou_0_30_conf_0_05": bool(
            best
            and best["iou_to_approx_gt"] >= 0.30
            and best["confidence"] >= 0.05
        ),
        "hit_iou_0_30_conf_0_10": bool(
            best
            and best["iou_to_approx_gt"] >= 0.30
            and best["confidence"] >= 0.10
        ),
    }


def run_text_prompt_matrix(
    assets: dict[str, dict[str, Any]], output: Path
) -> dict[str, Any]:
    print(f"[TEXT] loading {WEIGHTS}", flush=True)
    start = time.perf_counter()
    model = YOLOE(WEIGHTS)
    load_ms = round((time.perf_counter() - start) * 1000, 2)

    results: dict[str, Any] = {}
    for prompt_index, phrase in enumerate(PROMPTS, start=1):
        start = time.perf_counter()
        model.set_classes([phrase])
        setup_ms = round((time.perf_counter() - start) * 1000, 2)
        phrase_assets: dict[str, Any] = {}

        for asset_id, asset in assets.items():
            start = time.perf_counter()
            prediction = model.predict(
                asset["path"],
                imgsz=640,
                conf=0.01,
                device="cpu",
                verbose=False,
                max_det=100,
                nms=True,
                agnostic_nms=True,
            )[0]
            elapsed_ms = round((time.perf_counter() - start) * 1000, 2)
            rendered = output / (
                f"text_{prompt_index:02d}_{asset_id}.jpg"
            )
            payload = collect_result(prediction, rendered)
            payload["inference_ms"] = elapsed_ms
            payload["summary"] = summarize_detections(
                payload["detections"], asset
            )
            phrase_assets[asset_id] = payload

        positive_hits_005 = sum(
            value["summary"]["hit_iou_0_30_conf_0_05"]
            for asset_id, value in phrase_assets.items()
            if assets[asset_id].get("expected_target")
        )
        positive_hits_010 = sum(
            value["summary"]["hit_iou_0_30_conf_0_10"]
            for asset_id, value in phrase_assets.items()
            if assets[asset_id].get("expected_target")
        )
        negative = phrase_assets["competitor_only_negative"]["summary"]
        results[phrase] = {
            "prompt_setup_ms": setup_ms,
            "positive_hits_iou_0_30_conf_0_05": positive_hits_005,
            "positive_hits_iou_0_30_conf_0_10": positive_hits_010,
            "positive_image_count": sum(
                bool(asset.get("expected_target")) for asset in assets.values()
            ),
            "negative_crop_detections_conf_0_10": negative[
                "counts_at_thresholds"
            ]["0.1"],
            "negative_crop_detections_conf_0_20": negative[
                "counts_at_thresholds"
            ]["0.2"],
            "assets": phrase_assets,
        }
        print(
            f"[TEXT] {phrase}: hits@0.05={positive_hits_005}/5 "
            f"hits@0.10={positive_hits_010}/5 "
            f"negative@0.10={negative['counts_at_thresholds']['0.1']}",
            flush=True,
        )

    del model
    gc.collect()
    return {
        "checkpoint": WEIGHTS,
        "model_load_ms": load_ms,
        "imgsz": 640,
        "confidence_floor": 0.01,
        "nms": True,
        "agnostic_nms": True,
        "max_det": 100,
        "phrases": PROMPTS,
        "results": results,
    }


def run_visual_prompt(
    assets: dict[str, dict[str, Any]], output: Path
) -> dict[str, Any]:
    reference = assets["mixue_front_day"]
    reference_box = np.asarray(
        [norm_box_to_pixels(reference["gt_box_norm"], reference["width"], reference["height"])],
        dtype=np.float32,
    )
    visual_prompts = {
        "bboxes": reference_box,
        "cls": np.asarray([0], dtype=np.int64),
    }

    print("[VISUAL] loading visual-prompt model", flush=True)
    start = time.perf_counter()
    model = YOLOE(WEIGHTS)
    load_ms = round((time.perf_counter() - start) * 1000, 2)

    results: dict[str, Any] = {}
    target_ids = [
        "mixue_front_day",
        "mixue_mall_front",
        "mixue_street_front",
        "mixue_corner_store",
        "mixue_distant_competitors",
        "competitor_only_negative",
    ]
    for asset_id in target_ids:
        asset = assets[asset_id]
        start = time.perf_counter()
        prediction = model.predict(
            asset["path"],
            refer_image=reference["path"],
            visual_prompts=visual_prompts,
            predictor=YOLOEVPSegPredictor,
            imgsz=640,
            conf=0.05,
            nms=True,
            agnostic_nms=True,
            device="cpu",
            verbose=False,
            max_det=100,
        )[0]
        elapsed_ms = round((time.perf_counter() - start) * 1000, 2)
        rendered = output / f"visual_{asset_id}.jpg"
        payload = collect_result(prediction, rendered)
        payload["inference_ms"] = elapsed_ms
        payload["summary"] = summarize_detections(
            payload["detections"], asset
        )
        payload["filtered_detections"] = class_agnostic_nms(
            payload["detections"], 0.50
        )
        results[asset_id] = payload
        best_match = payload["summary"]["best_match_to_approx_gt"]
        best_iou = (
            best_match["iou_to_approx_gt"] if best_match is not None else 0.0
        )
        print(
            f"[VISUAL] {asset_id}: n={payload['detection_count']} "
            f"max={payload['summary']['max_confidence']:.3f} "
            f"iou={best_iou:.3f}",
            flush=True,
        )

    del model
    gc.collect()
    return {
        "checkpoint": WEIGHTS,
        "reference_image": reference["id"],
        "reference_box_norm": reference["gt_box_norm"],
        "reference_box_xyxy": reference_box.round(2).tolist(),
        "reference_prompt_class": 0,
        "model_load_ms": load_ms,
        "imgsz": 640,
        "confidence_threshold": 0.05,
        "max_det": 100,
        "results": results,
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("yoloe-lab/out/mixue-sign-v001"),
    )
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)

    assets = download_assets(output)
    report: dict[str, Any] = {
        "benchmark": "BlueStar Mixue storefront sign benchmark v0.0.1",
        "checkpoint": WEIGHTS,
        "environment": {
            "python": platform.python_version(),
            "platform": platform.platform(),
            "torch": torch.__version__,
            "ultralytics": ultralytics.__version__,
            "device": "CPU",
            "torch_threads": torch.get_num_threads(),
        },
        "asset_notes": [
            "Five positive real storefront photographs and one negative competitor-only crop.",
            "Approximate manual sign boxes are used only for pilot hit ranking.",
            "No mAP claim is made; boxes are not independently audited ground truth.",
            "Host CPU results are not vivo X200 Pro measurements.",
            "Text and visual prompts are tested separately; confidence is not calibrated probability.",
        ],
        "assets": {
            asset_id: {key: value for key, value in asset.items() if key != "path"}
            for asset_id, asset in assets.items()
        },
        "text_prompt_matrix": None,
        "visual_prompt": None,
    }
    (output / "report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
    )

    try:
        report["text_prompt_matrix"] = run_text_prompt_matrix(assets, output)
        (output / "report.json").write_text(
            json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
        )
        report["visual_prompt"] = run_visual_prompt(assets, output)
        report["peak_process_rss_mb"] = round(
            resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024.0, 2
        )
        report["status"] = "completed"
    except Exception as exc:
        report["status"] = "failed"
        report["error"] = repr(exc)
        report["traceback"] = __import__("traceback").format_exc()
        report["peak_process_rss_mb"] = round(
            resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024.0, 2
        )
        (output / "report.json").write_text(
            json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
        )
        raise

    (output / "report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    print(
        f"[DONE] status={report['status']} report={output / 'report.json'}",
        flush=True,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
