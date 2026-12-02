#!/usr/bin/env python3
"""YOLOE-26 natural-language target-search benchmark v0.0.2.

This experiment compares short Chinese object labels with natural Chinese
commands, tests the prompt-free NMS/NMS-free heads, and records false positives
on unrelated real photographs. It is a qualitative pilot, not an mAP benchmark.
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

import torch
import ultralytics
from ultralytics import YOLOE

import real_world_benchmark as lab


PROMPT_GROUPS: dict[str, list[str]] = {
    "restroom": [
        "卫生间",
        "厕所",
        "洗手间",
        "公共厕所",
        "卫生间标识",
        "厕所标志",
        "男卫生间标识",
        "女卫生间标识",
        "无障碍卫生间标识",
        "帮我找卫生间",
        "帮我找厕所",
        "找一下洗手间",
        "find a restroom",
        "restroom sign",
    ],
    "exit": [
        "出口",
        "安全出口",
        "紧急出口",
        "逃生出口",
        "出口标识",
        "紧急出口标识",
        "帮我找出口",
        "找一下紧急出口",
        "find the exit",
        "emergency exit sign",
    ],
    "elevator": [
        "电梯",
        "升降机",
        "电梯标识",
        "电梯入口",
        "帮我找电梯",
        "找一下电梯",
        "find an elevator",
        "elevator sign",
    ],
    "food": [
        "食物",
        "米饭",
        "蔬菜",
        "一盘米饭和蔬菜",
        "food",
        "rice and vegetables",
    ],
}

ALL_ASSETS = [
    "restroom_signs",
    "all_gender_restroom",
    "airport_elevator_toilet_signs",
    "osaka_elevator_sign",
    "modern_exit_sign",
    "vegan_rice_vegetable_dish",
]

CONTROL_ASSETS = {
    "bus_control": {
        "url": "https://ultralytics.com/images/bus.jpg",
        "description": "Official Ultralytics control image containing a bus and people",
        "source": "Ultralytics documentation sample",
    },
    "zidane_control": {
        "url": "https://ultralytics.com/images/zidane.jpg",
        "description": "Official Ultralytics control image containing people and a football",
        "source": "Ultralytics documentation sample",
    },
}


def download_control_assets(output: Path) -> dict[str, dict[str, Any]]:
    directory = output / "control_images"
    directory.mkdir(parents=True, exist_ok=True)
    controls: dict[str, dict[str, Any]] = {}
    for asset_id, meta in CONTROL_ASSETS.items():
        path = directory / f"{asset_id}.jpg"
        if not path.exists() or path.stat().st_size == 0:
            response = lab.requests.get(
                meta["url"], headers=lab.HEADERS, timeout=(10, 60)
            )
            response.raise_for_status()
            path.write_bytes(response.content)
        with lab.Image.open(path) as image:
            image.verify()
        with lab.Image.open(path) as image:
            width, height = image.size
        controls[asset_id] = {
            **meta,
            "id": asset_id,
            "filename": path.name,
            "path": str(path),
            "width": width,
            "height": height,
            "bytes": path.stat().st_size,
            "sha256": lab.sha256_file(path),
        }
        print(
            f"[CONTROL] {asset_id}: {width}x{height} {path.stat().st_size} bytes",
            flush=True,
        )
    return controls


def save_report(report: dict[str, Any], output: Path) -> None:
    report["peak_process_rss_mb"] = round(
        resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024.0, 2
    )
    (output / "target-search-report.json").write_text(
        json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8"
    )


def safe_result(result: Any, image_path: Path, conf: float) -> dict[str, Any]:
    has_boxes = result.boxes is not None and len(result.boxes) > 0
    if has_boxes:
        payload = lab.collect_result(result, image_path)
    else:
        payload = {
            "detections": [],
            "detection_count": 0,
            "mask_count": 0,
            "annotated_image": None,
        }
    detections = payload["detections"]
    payload["filtered_detections"] = lab.class_agnostic_nms(detections, 0.5)
    payload["raw_detection_count"] = len(detections)
    payload["filtered_detection_count"] = len(payload["filtered_detections"])
    payload["confidence_threshold"] = conf
    payload["counts_at_thresholds"] = {
        str(t): sum(d["confidence"] >= t for d in detections)
        for t in (0.05, 0.10, 0.20, 0.30, 0.50)
    }
    payload["max_confidence"] = max(
        (d["confidence"] for d in detections), default=0.0
    )
    return payload


def run_prompt_free(assets: dict[str, dict[str, Any]], output: Path) -> dict[str, Any]:
    target_categories = [
        "restroom",
        "bathroom",
        "exit",
        "elevator",
        "elevator door",
        "elevator lobby",
        "wheelchair",
        "stairs",
        "stairwell",
        "sign",
        "signage",
        "road sign",
        "parking sign",
        "warning sign",
        "person",
        "bus",
        "football",
    ]
    controls = download_control_assets(output)
    pf_assets = {**assets, **controls}
    pf_asset_ids = ALL_ASSETS + list(CONTROL_ASSETS.keys())
    report: dict[str, Any] = {
        "checkpoint": lab.PF_WEIGHTS,
        "control_assets": {
            aid: {k: v for k, v in asset.items() if k != "path"}
            for aid, asset in controls.items()
        },
        "purpose": (
            "Compare the actual YOLOE-26 one-to-many and one-to-one heads, "
            "validate class filtering, and inspect the built-in 4,585-name vocabulary"
        ),
        "ultralytics_version": ultralytics.__version__,
        "requested_nms_modes": [true for true in []] if False else [True, False],
        "max_det": 300,
        "class_filter_validation": "API class filter compared with manual filtering of unfiltered detections",
        "target_categories": target_categories,
        "modes": {},
    }
    for nms in (True, False):
        mode_name = "nms" if nms else "nms_free"
        conf = 0.25 if nms else 0.01
        print(f"[PF] starting {mode_name} conf={conf}", flush=True)
        model = YOLOE(lab.PF_WEIGHTS)
        raw_names = model.names
        if isinstance(raw_names, dict):
            vocabulary = {
                str(name).strip().lower(): int(class_id)
                for class_id, name in raw_names.items()
            }
        else:
            vocabulary = {
                str(name).strip().lower(): class_id
                for class_id, name in enumerate(raw_names)
            }
        if "vocabulary_size" not in report:
            report["vocabulary_size"] = len(vocabulary)
            report["vocabulary_matches"] = {
                name: vocabulary.get(name) for name in target_categories
            }
        mode_results: dict[str, Any] = {
            "head_configuration": {
                "requested_nms": nms,
                "loaded_head_end2end": bool(getattr(model.model.model[-1], "end2end", False)),
                "head_class": type(model.model.model[-1]).__name__,
                "confidence_threshold": conf,
                "max_det": 300,
                "agnostic_nms": True,
            },
            "unfiltered": {},
            "class_filtered": {},
            "manual_class_filtered": {},
        }

        # First preserve the ordinary prompt-free output for comparison.
        for asset_id in pf_asset_ids:
            asset = pf_assets[asset_id]
            try:
                start = time.perf_counter()
                prediction = model.predict(
                    asset["path"],
                    imgsz=640,
                    conf=conf,
                    device="cpu",
                    verbose=False,
                    max_det=300,
                    nms=nms,
                    agnostic_nms=True,
                )[0]
                elapsed = round((time.perf_counter() - start) * 1000, 2)
                if asset_id == pf_asset_ids[0]:
                    backend = getattr(getattr(model, "predictor", None), "model", None)
                    mode_results["head_configuration"]["predictor_backend_end2end"] = bool(
                        getattr(backend, "end2end", False)
                    )
                payload = safe_result(
                    prediction,
                    output / f"pf_{mode_name}_{asset_id}.jpg",
                    conf,
                )
                payload["inference_ms"] = elapsed
                mode_results["unfiltered"][asset_id] = payload
                print(
                    f"[PF:{mode_name}] {asset_id}: "
                    f"{payload['detection_count']} boxes; "
                    f"top={[(d['class_name'], d['confidence']) for d in payload['detections'][:6]]}",
                    flush=True,
                )
            except Exception as exc:
                mode_results["unfiltered"][asset_id] = {"error": repr(exc)}
                print(f"[PF:{mode_name}] {asset_id} failed: {exc!r}", flush=True)

        # Compare model-side class filtering with an independent manual filter
        # over the same unfiltered detections. This also exposes truncation issues.
        for category in target_categories:
            class_id = vocabulary.get(category)
            if class_id is None:
                mode_results["manual_class_filtered"][category] = {
                    "class_id": None,
                    "status": "not_in_vocabulary",
                    "assets": {},
                }
                continue
            manual_assets: dict[str, Any] = {}
            for asset_id in pf_asset_ids:
                source = mode_results["unfiltered"].get(asset_id, {})
                if "error" in source:
                    manual_assets[asset_id] = {"error": source["error"]}
                    continue
                selected = [
                    detection for detection in source.get("detections", [])
                    if detection.get("class_id") == class_id
                ]
                manual_assets[asset_id] = {
                    "class_id": class_id,
                    "detection_count": len(selected),
                    "max_confidence": max(
                        (d["confidence"] for d in selected), default=0.0
                    ),
                    "detections": selected,
                }
            mode_results["manual_class_filtered"][category] = {
                "class_id": class_id,
                "status": "tested",
                "assets": manual_assets,
            }

        # Then test each exact built-in class independently through the API.
        # On current Ultralytics, this must filter candidates before max_det.
        for category in target_categories:
            class_id = vocabulary.get(category)
            if class_id is None:
                mode_results["class_filtered"][category] = {
                    "class_id": None,
                    "status": "not_in_vocabulary",
                    "assets": {},
                }
                continue
            category_results: dict[str, Any] = {}
            for asset_id in pf_asset_ids:
                asset = pf_assets[asset_id]
                try:
                    start = time.perf_counter()
                    prediction = model.predict(
                        asset["path"],
                        imgsz=640,
                        conf=conf,
                        device="cpu",
                        verbose=False,
                        max_det=300,
                        nms=nms,
                        agnostic_nms=True,
                        classes=[class_id],
                    )[0]
                    elapsed = round((time.perf_counter() - start) * 1000, 2)
                    payload = safe_result(
                        prediction,
                        output / f"pf_{mode_name}_{category.replace(' ', '_')}_{asset_id}.jpg",
                        conf,
                    )
                    payload["inference_ms"] = elapsed
                    category_results[asset_id] = payload
                except Exception as exc:
                    category_results[asset_id] = {"error": repr(exc)}
            mode_results["class_filtered"][category] = {
                "class_id": class_id,
                "status": "tested",
                "assets": category_results,
            }
            concise = {
                aid: (
                    round(value.get("max_confidence", 0.0), 4),
                    value.get("filtered_detection_count", 0),
                )
                for aid, value in category_results.items()
                if "error" not in value
            }
            manual_assets_for_category = mode_results["manual_class_filtered"][category]["assets"]
            manual_counts = {
                aid: value.get("detection_count", 0)
                for aid, value in manual_assets_for_category.items()
                if "error" not in value
            }
            print(
                f"[PF-FILTER:{mode_name}] {category} id={class_id}: "
                f"api={concise} manual={manual_counts}",
                flush=True,
            )

        report["modes"][mode_name] = mode_results
        del model
        gc.collect()
    return report


def run_text_prompts(
    assets: dict[str, dict[str, Any]], output: Path, full_report: dict[str, Any]
) -> dict[str, Any]:
    print(f"[TEXT] loading {lab.WEIGHTS}", flush=True)
    model = YOLOE(lab.WEIGHTS)
    results: dict[str, Any] = {
        "checkpoint": lab.WEIGHTS,
        "device": "CPU",
        "imgsz": 640,
        "confidence_threshold": 0.05,
        "prompt_groups": {},
        "notes": [
            "Each phrase is tested alone so labels do not compete in one multi-class prompt.",
            "Every phrase is tested against all six images, including unrelated negative scenes.",
            "Natural-language commands are compared with short noun labels.",
            "Confidence is not calibrated probability; no mAP is claimed because manual ground truth boxes are not yet annotated.",
        ],
    }
    full_report["text_prompt"] = results
    save_report(full_report, output)
    for group, phrases in PROMPT_GROUPS.items():
        group_results: dict[str, Any] = {}
        for index, phrase in enumerate(phrases, start=1):
            print(f"[TEXT] group={group} phrase={phrase}", flush=True)
            try:
                start = time.perf_counter()
                model.set_classes([phrase])
                setup_ms = round((time.perf_counter() - start) * 1000, 2)
                phrase_results: dict[str, Any] = {}
                for asset_id in ALL_ASSETS:
                    asset = assets[asset_id]
                    try:
                        start = time.perf_counter()
                        prediction = model.predict(
                            asset["path"],
                            imgsz=640,
                            conf=0.05,
                            device="cpu",
                            verbose=False,
                            max_det=100,
                        )[0]
                        elapsed = round((time.perf_counter() - start) * 1000, 2)
                        payload = safe_result(
                            prediction,
                            output / f"text_{group}_{index:02d}_{asset_id}.jpg",
                            0.05,
                        )
                        payload["inference_ms"] = elapsed
                        phrase_results[asset_id] = payload
                    except Exception as exc:
                        phrase_results[asset_id] = {"error": repr(exc)}
                group_results[phrase] = {
                    "prompt_setup_ms": setup_ms,
                    "assets": phrase_results,
                }
                concise = {
                    aid: (
                        round(value.get("max_confidence", 0.0), 4),
                        value.get("filtered_detection_count", 0),
                    )
                    for aid, value in phrase_results.items()
                    if "error" not in value
                }
                print(f"[TEXT] {phrase}: {concise}", flush=True)
            except Exception as exc:
                group_results[phrase] = {"error": repr(exc)}
                print(f"[TEXT] prompt setup failed for {phrase}: {exc!r}", flush=True)
            results["prompt_groups"][group] = group_results
            full_report["text_prompt"] = results
            save_report(full_report, output)
        results["prompt_groups"][group] = group_results
    del model
    gc.collect()
    return results


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("yoloe-lab/out/target-search-v002"),
    )
    args = parser.parse_args()
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    torch.set_num_threads(2)
    torch.set_num_interop_threads(1)

    assets = lab.download_assets(output / "source_images")
    report: dict[str, Any] = {
        "benchmark": "BlueStar YOLOE-26 natural-language target-search v0.0.4",
        "environment": {
            "python": platform.python_version(),
            "platform": platform.platform(),
            "torch": torch.__version__,
            "device": "CPU",
            "torch_threads": 2,
        },
        "assets": {
            aid: {
                k: v
                for k, v in asset.items()
                if k not in {"path"}
            }
            for aid, asset in assets.items()
        },
        "status": "running",
        "errors": {},
    }
    save_report(report, output)

    try:
        report["prompt_free"] = run_prompt_free(assets, output)
    except Exception as exc:
        report["errors"]["prompt_free"] = repr(exc)
    save_report(report, output)

    try:
        report["text_prompt"] = run_text_prompts(assets, output, report)
    except Exception as exc:
        report["errors"]["text_prompt"] = repr(exc)
    report["status"] = "completed" if not report["errors"] else "partial_failure"
    save_report(report, output)
    print(
        f"[DONE] status={report['status']} errors={report['errors']}",
        flush=True,
    )
    return 0 if not report["errors"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
