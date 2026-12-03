#!/usr/bin/env python3
"""Real-photo YOLOE-26 prompt-free/text/visual pilot for BlueStar.

Downloads a small, attribution-documented pilot set from Wikimedia Commons.
This is a host CPU research benchmark, not an Android or product accuracy test.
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

import requests
import torch
from PIL import Image
from ultralytics import YOLOE
from ultralytics.models.yolo.yoloe.predict import YOLOEVPSegPredictor

from probe import (
    WEIGHTS,
    class_agnostic_nms,
    collect_result,
    sha256_file,
)

PF_WEIGHTS = "yoloe-26n-seg-pf.pt"
HEADERS = {
    "User-Agent": "Mozilla/5.0 (compatible; BlueStar-YOLOE-Research/0.1; benchmark)",
    "Referer": "https://commons.wikimedia.org/",
}

# Publicly accessible real photographs. Attribution and license metadata are
# retained in the JSON report and must accompany any redistribution.
ASSETS: dict[str, dict[str, Any]] = {
    "restroom_signs": {
        "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/5/5d/Restroom_signs.jpg/960px-Restroom_signs.jpg",
        "description": "Real restroom wayfinding signs: male and female pictograms on a wooden wall",
        "expected": ["male restroom sign", "female restroom sign", "restroom"],
        "author": "daveynin",
        "source_page": "https://commons.wikimedia.org/wiki/File:Restroom_signs.jpg",
        "license": "CC BY 2.0",
        "license_url": "https://creativecommons.org/licenses/by/2.0/",
    },
    "all_gender_restroom": {
        "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/8/83/All_gender_restroom_sign.jpg/960px-All_gender_restroom_sign.jpg",
        "description": "Real all-gender restroom sign with wheelchair accessibility pictogram",
        "expected": ["restroom sign", "accessible restroom sign", "wheelchair symbol"],
        "author": "Kaldari",
        "source_page": "https://commons.wikimedia.org/wiki/File:All_gender_restroom_sign.jpg",
        "license": "CC0 1.0",
        "license_url": "https://creativecommons.org/publicdomain/zero/1.0/",
    },
    "airport_elevator_toilet_signs": {
        "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/4/4f/Elevator_sign_at_Rajiv_Gandhi_International_Airport%2C_hyderabad.jpg/960px-Elevator_sign_at_Rajiv_Gandhi_International_Airport%2C_hyderabad.jpg",
        "description": "Real airport wayfinding board showing elevator and toilets with pictograms and multilingual text",
        "expected": ["elevator sign", "elevator pictogram", "wayfinding sign"],
        "author": "Wasiul Bahar",
        "source_page": "https://commons.wikimedia.org/wiki/File:Elevator_sign_at_Rajiv_Gandhi_International_Airport,_hyderabad.jpg",
        "license": "CC BY-SA 4.0",
        "license_url": "https://creativecommons.org/licenses/by-sa/4.0/",
    },
    "osaka_elevator_sign": {
        "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/6/65/Ashiharabashi_Station_Elevator_sign_Japanese_drum.jpg/960px-Ashiharabashi_Station_Elevator_sign_Japanese_drum.jpg",
        "description": "Real Osaka station elevator pictograms on a Japanese drum and wall signs",
        "expected": ["elevator pictogram", "elevator sign"],
        "author": "切干大根",
        "source_page": "https://commons.wikimedia.org/wiki/File:Ashiharabashi_Station_Elevator_sign_Japanese_drum.jpg",
        "license": "CC BY-SA 4.0",
        "license_url": "https://creativecommons.org/licenses/by-sa/4.0/",
    },
    "modern_exit_sign": {
        "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/9/94/Modern_exit_sign.jpg/960px-Modern_exit_sign.jpg",
        "description": "Real illuminated green emergency exit sign with running-person pictogram and arrow",
        "expected": ["exit sign", "emergency exit sign"],
        "author": "Sev6nWiki",
        "source_page": "https://commons.wikimedia.org/wiki/File:Modern_exit_sign.jpg",
        "license": "CC0 1.0",
        "license_url": "https://creativecommons.org/publicdomain/zero/1.0/",
    },
    "vegan_rice_vegetable_dish": {
        "url": "https://thumb.wikimedia.org/wikipedia/commons/thumb/c/ce/Vegan_dish_with_rice_and_vegetables.jpg/960px-Vegan_dish_with_rice_and_vegetables.jpg",
        "description": "Real photograph of a prepared rice and vegetable dish",
        "expected": ["food", "rice", "vegetables", "prepared dish"],
        "author": "Lauren Stephan",
        "source_page": "https://commons.wikimedia.org/wiki/File:Vegan_dish_with_rice_and_vegetables.jpg",
        "license": "CC BY-SA 4.0",
        "license_url": "https://creativecommons.org/licenses/by-sa/4.0/",
    },
}

PROMPT_PROFILES = {
    "english": {
        "prompts": [
            "restroom sign",
            "bathroom sign",
            "toilet sign",
            "men's restroom sign",
            "women's restroom sign",
            "accessible restroom sign",
            "wheelchair symbol",
            "emergency exit sign",
            "exit sign",
            "elevator sign",
            "elevator",
            "lift",
            "food",
            "rice",
            "vegetables",
        ],
        "single_targets": {
            "restroom sign": ["restroom_signs", "all_gender_restroom", "airport_elevator_toilet_signs"],
            "toilet sign": ["restroom_signs", "airport_elevator_toilet_signs"],
            "men's restroom sign": ["restroom_signs"],
            "women's restroom sign": ["restroom_signs"],
            "accessible restroom sign": ["all_gender_restroom"],
            "exit sign": ["modern_exit_sign"],
            "emergency exit sign": ["modern_exit_sign"],
            "elevator sign": ["airport_elevator_toilet_signs", "osaka_elevator_sign"],
            "elevator": ["airport_elevator_toilet_signs", "osaka_elevator_sign"],
            "food": ["vegan_rice_vegetable_dish"],
            "rice": ["vegan_rice_vegetable_dish"],
            "vegetables": ["vegan_rice_vegetable_dish"],
        },
    },
    "chinese": {
        "prompts": [
            "卫生间标识",
            "厕所标志",
            "男卫生间标识",
            "女卫生间标识",
            "无障碍卫生间标识",
            "轮椅标志",
            "紧急出口标识",
            "出口标识",
            "电梯标识",
            "电梯",
            "食物",
            "米饭",
            "蔬菜",
        ],
        "single_targets": {
            "卫生间标识": ["restroom_signs", "all_gender_restroom", "airport_elevator_toilet_signs"],
            "厕所标志": ["restroom_signs", "airport_elevator_toilet_signs"],
            "男卫生间标识": ["restroom_signs"],
            "女卫生间标识": ["restroom_signs"],
            "无障碍卫生间标识": ["all_gender_restroom"],
            "紧急出口标识": ["modern_exit_sign"],
            "出口标识": ["modern_exit_sign"],
            "电梯标识": ["airport_elevator_toilet_signs", "osaka_elevator_sign"],
            "电梯": ["airport_elevator_toilet_signs", "osaka_elevator_sign"],
            "食物": ["vegan_rice_vegetable_dish"],
            "米饭": ["vegan_rice_vegetable_dish"],
            "蔬菜": ["vegan_rice_vegetable_dish"],
        },
    },
}

def download_assets(directory: Path) -> dict[str, dict[str, Any]]:
    directory.mkdir(parents=True, exist_ok=True)
    assets: dict[str, dict[str, Any]] = {}
    for asset_id, meta in ASSETS.items():
        path = directory / f"{asset_id}.jpg"
        if not path.exists() or path.stat().st_size == 0:
            last_error = None
            for attempt in range(5):
                try:
                    response = requests.get(
                        meta["url"], headers=HEADERS, timeout=(10, 30)
                    )
                    if response.status_code == 429 or response.status_code >= 500:
                        last_error = requests.HTTPError(
                            f"HTTP {response.status_code} while downloading {asset_id}",
                            response=response,
                        )
                        retry_after = response.headers.get("Retry-After")
                        try:
                            delay = min(float(retry_after), 30.0) if retry_after else min(2.0 * (2 ** attempt), 30.0)
                        except ValueError:
                            delay = min(2.0 * (2 ** attempt), 30.0)
                        print(
                            f"[DATA] {asset_id}: HTTP {response.status_code}; "
                            f"retry {attempt + 1}/5 after {delay:.1f}s",
                            flush=True,
                        )
                        time.sleep(delay)
                        continue
                    response.raise_for_status()
                    path.write_bytes(response.content)
                    last_error = None
                    break
                except requests.RequestException as exc:
                    last_error = exc
                    delay = min(2.0 * (2 ** attempt), 30.0)
                    print(
                        f"[DATA] {asset_id}: {exc}; retry {attempt + 1}/5 after {delay:.1f}s",
                        flush=True,
                    )
                    time.sleep(delay)
            if last_error is not None:
                raise last_error
            if not path.exists() or path.stat().st_size == 0:
                raise RuntimeError(f"Could not download benchmark image: {asset_id}")
            # Keep requests to Wikimedia Commons sequential and gentle.
            time.sleep(1.0)
        with Image.open(path) as image:
            image.verify()
        with Image.open(path) as image:
            width, height = image.size
        assets[asset_id] = {
            **meta,
            "id": asset_id,
            "filename": path.name,
            "path": str(path),
            "width": width,
            "height": height,
            "bytes": path.stat().st_size,
            "sha256": sha256_file(path),
        }
        print(f"[DATA] {asset_id}: {width}x{height} {path.stat().st_size} bytes", flush=True)
    return assets


def infer_one(model: Any, asset: dict[str, Any], output: Path, mode: str, conf: float = 0.10) -> dict[str, Any]:
    start = time.perf_counter()
    result = model.predict(
        asset["path"],
        imgsz=640,
        conf=conf,
        device="cpu",
        verbose=False,
        max_det=100,
    )[0]
    elapsed = round((time.perf_counter() - start) * 1000, 2)
    payload = collect_result(result, output)
    payload["inference_ms"] = elapsed
    payload["confidence_threshold"] = conf
    payload["counts_at_thresholds"] = {
        str(t): sum(d["confidence"] >= t for d in payload["detections"])
        for t in (0.10, 0.25, 0.40, 0.60)
    }
    return payload


def run_prompt_free(assets: dict[str, dict[str, Any]], output: Path) -> dict[str, Any]:
    print(f"[PF] loading {PF_WEIGHTS}", flush=True)
    start = time.perf_counter()
    model = YOLOE(PF_WEIGHTS)
    load_ms = round((time.perf_counter() - start) * 1000, 2)
    results = {}
    for asset_id, asset in assets.items():
        payload = infer_one(
            model, asset, output / f"pf_{asset_id}.jpg", "prompt_free", conf=0.10
        )
        results[asset_id] = payload
        top = sorted(payload["detections"], key=lambda x: x["confidence"], reverse=True)[:8]
        print(
            f"[PF] {asset_id}: {payload['detection_count']} boxes; "
            f"top={[(x['class_name'], x['confidence']) for x in top]}",
            flush=True,
        )
    del model
    gc.collect()
    return {
        "mode": "prompt_free",
        "checkpoint": PF_WEIGHTS,
        "model_load_ms": load_ms,
        "images": results,
    }


def run_text_prompt(assets: dict[str, dict[str, Any]], output: Path) -> dict[str, Any]:
    print(f"[TEXT] loading {WEIGHTS}", flush=True)
    start = time.perf_counter()
    model = YOLOE(WEIGHTS)
    load_ms = round((time.perf_counter() - start) * 1000, 2)

    profiles: dict[str, Any] = {}
    for language, profile in PROMPT_PROFILES.items():
        prompts = profile["prompts"]
        print(f"[TEXT:{language}] setting {len(prompts)} prompts", flush=True)
        start = time.perf_counter()
        model.set_classes(prompts)
        setup_ms = round((time.perf_counter() - start) * 1000, 2)

        multi_results = {}
        for asset_id, asset in assets.items():
            payload = infer_one(
                model,
                asset,
                output / f"text_multi_{language}_{asset_id}.jpg",
                f"text_multi_{language}",
                conf=0.10,
            )
            multi_results[asset_id] = payload
            top = sorted(
                payload["detections"], key=lambda x: x["confidence"], reverse=True
            )[:8]
            print(
                f"[TEXT-MULTI:{language}] {asset_id}: "
                f"{payload['detection_count']} boxes; "
                f"top={[(x['class_name'], x['confidence']) for x in top]}",
                flush=True,
            )

        single_results = {}
        for prompt, asset_ids in profile["single_targets"].items():
            model.set_classes([prompt])
            prompt_images = {}
            safe_prompt = "".join(
                ch if ch.isalnum() else "_" for ch in prompt
            ).strip("_")
            for asset_id in asset_ids:
                asset = assets[asset_id]
                payload = infer_one(
                    model,
                    asset,
                    output / f"text_single_{language}_{safe_prompt}_{asset_id}.jpg",
                    f"text_single_{language}",
                    conf=0.10,
                )
                prompt_images[asset_id] = payload
                print(
                    f"[TEXT-SINGLE:{language}] {prompt} -> {asset_id}: "
                    f"{payload['detection_count']} boxes "
                    f"{[(x['class_name'], x['confidence']) for x in payload['detections'][:5]]}",
                    flush=True,
                )
            single_results[prompt] = prompt_images

        profiles[language] = {
            "prompts": prompts,
            "prompt_setup_ms": setup_ms,
            "multi_prompt_images": multi_results,
            "single_prompt_images": single_results,
        }

    del model
    gc.collect()
    return {
        "mode": "text_prompt",
        "checkpoint": WEIGHTS,
        "model_load_ms": load_ms,
        "language_profiles": profiles,
        "notes": [
            "English and Chinese are evaluated as separate prompt profiles to avoid cross-language class competition.",
            "Each single-prompt result is evaluated independently to reveal prompt wording sensitivity.",
        ],
    }

def run_visual_prompt(
    model: Any,
    reference: dict[str, Any],
    targets: list[dict[str, Any]],
    boxes: list[list[float]],
    prompt_label: str,
    output: Path,
) -> dict[str, Any]:
    prompts = {
        "bboxes": __import__("numpy").asarray(boxes, dtype="float32"),
        # Same class ID for every example: search for one concept, not competing classes.
        "cls": __import__("numpy").zeros((len(boxes),), dtype="int64"),
    }
    results = {}
    for target in targets:
        start = time.perf_counter()
        prediction = model.predict(
            target["path"],
            refer_image=reference["path"],
            visual_prompts=prompts,
            predictor=YOLOEVPSegPredictor,
            imgsz=640,
            conf=0.10,
            device="cpu",
            verbose=False,
            max_det=100,
        )[0]
        elapsed = round((time.perf_counter() - start) * 1000, 2)
        payload = collect_result(
            prediction, output / f"visual_{prompt_label.replace(' ', '_')}_{target['id']}.jpg"
        )
        for detection in payload["detections"]:
            detection["mapped_prompt_label"] = prompt_label
        payload["filtered_detections"] = class_agnostic_nms(payload["detections"], 0.5)
        payload["inference_ms"] = elapsed
        results[target["id"]] = payload
        print(
            f"[VISUAL] {prompt_label} -> {target['id']}: "
            f"{payload['detection_count']} boxes; "
            f"{[(x['confidence'], x['xyxy']) for x in payload['detections'][:6]]}",
            flush=True,
        )
    return {
        "prompt_label": prompt_label,
        "reference_image": reference["id"],
        "reference_boxes_xyxy": boxes,
        "targets": results,
    }


def run_visual_profiles(assets: dict[str, dict[str, Any]], output: Path) -> dict[str, Any]:
    # Boxes are approximate pixel coordinates on the downloaded, full-resolution
    # reference photographs. They deliberately include the full sign pictogram.
    # Boxes are specified in original-image pixel coordinates, not preview coordinates.
    model = YOLOE(WEIGHTS)
    restroom_reference = assets["restroom_signs"]
    restroom_scale_x = restroom_reference["width"] / 1000.0
    restroom_scale_y = restroom_reference["height"] / 750.0
    restroom_boxes = [
        [135 * restroom_scale_x, 155 * restroom_scale_y, 335 * restroom_scale_x, 360 * restroom_scale_y],
        [700 * restroom_scale_x, 155 * restroom_scale_y, 905 * restroom_scale_x, 360 * restroom_scale_y],
    ]
    restroom_profile = run_visual_prompt(
        model,
        restroom_reference,
        [assets["all_gender_restroom"], assets["airport_elevator_toilet_signs"]],
        restroom_boxes,
        "restroom pictogram",
        output,
    )
    del model
    gc.collect()

    # Use a fresh unfused checkpoint for the second independent visual profile.
    model = YOLOE(WEIGHTS)
    elevator_reference = assets["osaka_elevator_sign"]
    elevator_scale_x = elevator_reference["width"] / 1000.0
    elevator_scale_y = elevator_reference["height"] / 667.0
    elevator_boxes = [
        [430 * elevator_scale_x, 75 * elevator_scale_y, 650 * elevator_scale_x, 345 * elevator_scale_y],
    ]
    elevator_profile = run_visual_prompt(
        model,
        elevator_reference,
        [assets["airport_elevator_toilet_signs"]],
        elevator_boxes,
        "elevator pictogram",
        output,
    )
    del model
    gc.collect()
    return {"restroom": restroom_profile, "elevator": elevator_profile}


def write_report(report: dict[str, Any], output: Path) -> Path:
    report["peak_process_rss_mb"] = round(
        resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024.0, 2
    )
    path = output / "real-world-report.json"
    path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[REPORT] saved {path}", flush=True)
    return path


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--output", type=Path, default=Path("yoloe-lab/out/real-world"))
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)

    report: dict[str, Any] = {
        "benchmark": "BlueStar YOLOE-26 real-photo pilot v0.2",
        "environment": {
            "python": platform.python_version(),
            "platform": platform.platform(),
            "torch": torch.__version__,
            "device": "CPU",
            "torch_threads": 2,
        },
        "notes": [
            "This is a small qualitative pilot set, not a statistically valid accuracy benchmark.",
            "No ground-truth bounding-box annotations are supplied; do not interpret detections as mAP or accuracy.",
            "The photographs are real public photographs with source and license attribution in assets.",
            "Host CPU latency and memory are not vivo X200 Pro measurements.",
            "Text/visual prompt modes use yoloe-26n-seg.pt; prompt-free mode uses yoloe-26n-seg-pf.pt.",
            "The prompt-free and prompted checkpoints are distinct and not interchangeable.",
            "Each inference mode is saved immediately so a later mode failure cannot erase earlier results.",
        ],
        "assets": {},
        "completed_modes": [],
        "errors": {},
        "status": "running",
    }
    write_report(report, output)

    try:
        report["assets"] = download_assets(output / "source_images")
        write_report(report, output)
    except Exception as exc:
        report["errors"]["download_assets"] = repr(exc)
        report["status"] = "failed"
        write_report(report, output)
        raise

    runners = [
        ("prompt_free", run_prompt_free),
        ("text_prompt", run_text_prompt),
        ("visual_prompt", run_visual_profiles),
    ]
    for mode, runner in runners:
        try:
            print(f"[MODE] starting {mode}", flush=True)
            report[mode] = runner(report["assets"], output)
            report["completed_modes"].append(mode)
        except Exception as exc:
            report["errors"][mode] = repr(exc)
            print(f"[MODE] {mode} failed: {exc!r}", flush=True)
        write_report(report, output)

    report["status"] = "completed" if not report["errors"] else "partial_failure"
    write_report(report, output)
    print(
        f"[DONE] status={report['status']} "
        f"completed_modes={report['completed_modes']} errors={list(report['errors'])}",
        flush=True,
    )
    return 0 if not report["errors"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
