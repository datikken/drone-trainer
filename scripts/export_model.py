#!/usr/bin/env python3
"""Export a trained Ultralytics model to a portable format.

Usage:
  .venv-ultralytics/bin/python scripts/export_model.py <model> --format FMT [--imgsz N] [--device D]

Supported --format values (any Ultralytics export arg):
  onnx, ncnn, torchscript, openvino, engine, litert (TFLite), mnn,
  paddle, coreml, saved_model, edgetpu, rknn, ...

The result is written next to the source checkpoint under runs/<model>/weights/.
"""
import argparse
import os


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("model", nargs="?", default="yolov11n")
    ap.add_argument("--format", required=True, help="export format (onnx, ncnn, torchscript, ...)")
    ap.add_argument("--imgsz", type=int, default=640)
    ap.add_argument("--device", default="cpu")
    args = ap.parse_args()

    HERE = os.path.dirname(os.path.abspath(__file__))
    ROOT = os.path.dirname(HERE)
    best = os.path.join(ROOT, "runs", args.model, "weights", "best.pt")
    if not os.path.exists(best):
        print(f">> no trained model at {best} — run training first", file=sys.stderr)
        return 1

    from ultralytics import YOLO

    model = YOLO(best)
    try:
        out = model.export(format=args.format, imgsz=args.imgsz, device=args.device)
    except Exception as e:
        print(f">> export failed: {e}", file=sys.stderr)
        return 1
    print(f">> exported '{args.format}' model to {out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
