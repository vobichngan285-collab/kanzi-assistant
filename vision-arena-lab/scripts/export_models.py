#!/usr/bin/env python3
from __future__ import annotations

import hashlib
import json
import shutil
from pathlib import Path

from ultralytics import YOLOE, YOLOWorld
import ultralytics

ROOT = Path(__file__).resolve().parents[1]
APP_ASSETS = ROOT / "app" / "src" / "main" / "assets"
WORLD_CLASSES = APP_ASSETS / "world_classes.json"
WORLD_CLASSES_EXPANDED = APP_ASSETS / "world_classes_expanded.json"
YOLOE_URL = "https://github.com/ultralytics/assets/releases/download/v8.4.0/yoloe-26n-seg-pf.pt"
WORLD_URL = "https://github.com/ultralytics/assets/releases/download/v8.4.0/yolov8s-worldv2.pt"


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def download(url: str, target: Path) -> None:
    import requests
    target.parent.mkdir(parents=True, exist_ok=True)
    if target.exists() and target.stat().st_size:
        return
    with requests.get(url, stream=True, timeout=(30, 600)) as response:
        response.raise_for_status()
        with target.open("wb") as output:
            for chunk in response.iter_content(1024 * 1024):
                if chunk:
                    output.write(chunk)


def main() -> None:
    weights_dir = ROOT / "build" / "weights"
    output_dir = ROOT / "build" / "models"
    weights_dir.mkdir(parents=True, exist_ok=True)
    output_dir.mkdir(parents=True, exist_ok=True)
    APP_ASSETS.mkdir(parents=True, exist_ok=True)

    world_classes = json.loads(WORLD_CLASSES.read_text(encoding="utf-8"))
    world_classes_expanded = json.loads(WORLD_CLASSES_EXPANDED.read_text(encoding="utf-8"))
    if len(world_classes) != 86:
        raise RuntimeError(f"Expected original 86-prompt baseline, got {len(world_classes)}")
    if world_classes_expanded[:len(world_classes)] != world_classes:
        raise RuntimeError("Expanded prompt list must preserve the original 86 prompts in order")
    if world_classes_expanded[len(world_classes):] != ["can", "soda can", "monitor", "computer monitor"]:
        raise RuntimeError("Expanded prompt suffix differs from the approved four diagnostic prompts")

    yoloe_pt = weights_dir / "yoloe-26n-seg-pf.pt"
    download(YOLOE_URL, yoloe_pt)
    yoloe = YOLOE(str(yoloe_pt))
    names = yoloe.names
    if not isinstance(names, dict) or len(names) != 4585:
        raise RuntimeError(f"Expected official YOLOE prompt-free vocabulary (4585), got {len(names)}")
    labels_path = APP_ASSETS / "yoloe_labels.json"
    labels_path.write_text(
        json.dumps({str(k): v for k, v in names.items()}, ensure_ascii=False, indent=2),
        encoding="utf-8"
    )
    yoloe_onnx = Path(yoloe.export(format="onnx", imgsz=640, dynamic=False, simplify=True, nms=None, device="cpu"))
    yoloe_out = output_dir / "yoloe-26n-seg-pf.onnx"
    shutil.copy2(yoloe_onnx, yoloe_out)

    world_pt = weights_dir / "yolov8s-worldv2.pt"
    download(WORLD_URL, world_pt)
    world_baseline = YOLOWorld(str(world_pt))
    world_baseline.set_classes(world_classes)
    world_baseline_onnx = Path(world_baseline.export(format="onnx", imgsz=640, dynamic=False, simplify=True, nms=None, device="cpu"))
    world_out = output_dir / "yolov8s-worldv2-arena.onnx"
    shutil.copy2(world_baseline_onnx, world_out)

    world_expanded = YOLOWorld(str(world_pt))
    world_expanded.set_classes(world_classes_expanded)
    world_expanded_onnx = Path(world_expanded.export(format="onnx", imgsz=640, dynamic=False, simplify=True, nms=None, device="cpu"))
    world_expanded_out = output_dir / "yolov8s-worldv2-arena-promptfix.onnx"
    shutil.copy2(world_expanded_onnx, world_expanded_out)

    import onnxruntime as ort
    model_records = []
    for path, source, prompt_count, checkpoint, prompt_set in [
        (yoloe_out, YOLOE_URL, 4585, yoloe_pt, "prompt-free"),
        (world_out, WORLD_URL, len(world_classes), world_pt, "baseline-86"),
        (world_expanded_out, WORLD_URL, len(world_classes_expanded), world_pt, "expanded-90")
    ]:
        session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
        inputs = [{"name": x.name, "shape": x.shape, "type": x.type} for x in session.get_inputs()]
        outputs = [{"name": x.name, "shape": x.shape, "type": x.type} for x in session.get_outputs()]
        if prompt_set != "prompt-free":
            shape = outputs[0]["shape"]
            channel_count = min(int(shape[1]), int(shape[2]))
            if channel_count != 4 + prompt_count:
                raise RuntimeError(f"{path.name}: expected {4 + prompt_count} output channels for {prompt_count} prompts, got {shape}")
        model_records.append({
            "file": path.name,
            "bytes": path.stat().st_size,
            "sha256": sha256(path),
            "source_checkpoint": source,
            "source_checkpoint_sha256": sha256(checkpoint),
            "prompt_count": prompt_count,
            "prompt_set": prompt_set,
            "inputs": inputs,
            "outputs": outputs,
        })
    provenance = {
        "schema_version": "bluestar-vision-arena-models-0.1",
        "ultralytics_version": ultralytics.__version__,
        "export_config": {
            "format": "onnx",
            "imgsz": 640,
            "dynamic": False,
            "simplify": True,
            "nms": None,
            "device": "cpu",
            "no_quantization": True
        },
        "ultralytics_predict_defaults": {"conf": 0.25, "iou": 0.50, "max_det": 300, "agnostic_nms": False, "imgsz": 640, "version": ultralytics.__version__},
        "world_prompt_list": world_classes,
        "world_prompt_list_expanded": world_classes_expanded,
        "models": model_records
    }
    provenance_json = json.dumps(provenance, ensure_ascii=False, indent=2)
    (output_dir / "MODEL_PROVENANCE.json").write_text(provenance_json, encoding="utf-8")
    (APP_ASSETS / "model_provenance.json").write_text(provenance_json, encoding="utf-8")
    (output_dir / "MODEL_PROVENANCE.txt").write_text(
        "BlueStar Vision Arena model export\n" +
        f"Ultralytics: {ultralytics.__version__}\n" +
        "ONNX export: imgsz=640, dynamic=false, simplify=true, nms=None, CPU, FP32\n" +
        "YOLOE: official yoloe-26n-seg-pf.pt, prompt-free 4,585-class vocabulary\n" +
        "YOLOv8s-Worldv2 baseline: official yolov8s-worldv2.pt, original 86-prompt Arena vocabulary; embeddings baked at export\n" +
        "YOLOv8s-Worldv2 comparison: same checkpoint, 90 prompts (baseline 86 + can, soda can, monitor, computer monitor)\n" +
        "No fine-tuning, pruning, quantization or model-weight modification.\n",
        encoding="utf-8"
    )
    print(json.dumps(provenance, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
