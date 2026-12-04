#!/usr/bin/env python3
"""Ultralytics fine-tune entry point.

Usage:
  .venv-ultralytics/bin/python scripts/train_ultralytics.py [model] [--epochs N] ...

Runs YOLO detection training on cfg/data.yaml and writes the retrained model
to runs/<model>/weights/best.pt.
"""
import argparse
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)

# model id -> ultralytics checkpoint (auto-downloaded on first use)
MODELS = {
    "yolov5n": "yolov5n.pt",
    "yolov5s": "yolov5s.pt",
    "yolov8n": "yolov8n.pt",
    "yolov8s": "yolov8s.pt",
    "yolov10n": "yolov10n.pt",
    "yolov11n": "yolo11n.pt",
    "yolov11s": "yolo11s.pt",
    "yolov12n": "yolo12n.pt",
    "yolov12s": "yolo12s.pt",
}

DATA_YAML = os.path.join(ROOT, "cfg", "data.yaml")


def main():
    ap = argparse.ArgumentParser(description="Ultralytics drone fine-tune")
    ap.add_argument("model", nargs="?", default="yolov11n", choices=sorted(MODELS))
    ap.add_argument("--epochs", type=int, default=100)
    ap.add_argument("--imgsz", type=int, default=640)
    ap.add_argument("--batch", type=int, default=16)
    ap.add_argument("--device", default="0")
    ap.add_argument("--project", default=os.path.join(ROOT, "runs"))
    args = ap.parse_args()

    # refresh train.txt / valid.txt so newly-added images are included
    import subprocess
    print(">> refreshing dataset split ...")
    subprocess.run([sys.executable, os.path.join(ROOT, "scripts", "split_train_valid.py")],
                   check=True, cwd=ROOT)

    from ultralytics import YOLO

    ckpt = MODELS[args.model]
    print(f">> training {args.model} ({ckpt}) for {args.epochs} epochs ...")
    model = YOLO(ckpt)
    model.train(
        data=DATA_YAML,
        epochs=args.epochs,
        imgsz=args.imgsz,
        batch=args.batch,
        device=args.device,
        project=args.project,
        name=args.model,
        exist_ok=True,
    )
    best = os.path.join(args.project, args.model, "weights", "best.pt")
    print(f">> done. retrained model: {best}")


if __name__ == "__main__":
    main()
