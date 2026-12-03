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
    if len(world_classes) < 50:
        raise RuntimeError("Arena World prompt list unexpectedly short")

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
    world = YOLOWorld(str(world_pt))
    world.set_classes(world_classes)
    world_onnx = Path(world.export(format="onnx", imgsz=640, dynamic=False, simplify=True, nms=None, device="cpu"))
    world_out = output_dir / "yolov8s-worldv2-arena.onnx"
    shutil.copy2(world_onnx, world_out)

    import onnxruntime as ort
    model_records = []
    for path, source, prompt_count, checkpoint in [
        (yoloe_out, YOLOE_URL, 4585, yoloe_pt),
        (world_out, WORLD_URL, len(world_classes), world_pt)
    ]:
        session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
        model_records.append({
            "file": path.name,
            "bytes": path.stat().st_size,
            "sha256": sha256(path),
            "source_checkpoint": source,
            "source_checkpoint_sha256": sha256(checkpoint),
            "prompt_count": prompt_count,
            "inputs": [{"name": x.name, "shape": x.shape, "type": x.type} for x in session.get_inputs()],
            "outputs": [{"name": x.name, "shape": x.shape, "type": x.type} for x in session.get_outputs()],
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
        "YOLOv8s-Worldv2: official yolov8s-worldv2.pt, fixed Arena vocabulary; embeddings baked at export\n" +
        "No fine-tuning, pruning, quantization or model-weight modification.\n",
        encoding="utf-8"
    )
    print(json.dumps(provenance, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
