#!/usr/bin/env python3
"""Test a retrained Ultralytics model: predict on an image, or validate (mAP).

Usage:
  .venv-ultralytics/bin/python scripts/test_ultralytics.py <model> --image IMG
  .venv-ultralytics/bin/python scripts/test_ultralytics.py <model> --video VID.mp4
  .venv-ultralytics/bin/python scripts/test_ultralytics.py <model> --val
"""
import argparse
import glob
import os
import sys

import cv2

# Force OpenCV's Qt backend to use X11 (XWayland) so cv2.imshow actually opens a
# window on Wayland/Hyprland (the bundled cv2 ships libqxcb.so but no wayland plugin).
os.environ["QT_QPA_PLATFORM"] = "xcb"

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
DATA_YAML = os.path.join(ROOT, "cfg", "data.yaml")

MODELS = {
    "yolov5n", "yolov5s",
    "yolov8n", "yolov8s",
    "yolov10n",
    "yolov11n", "yolov11s",
    "yolov12n", "yolov12s",
}

PRETRAINED_CHECKPOINTS = {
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


def find_weights(model):
    trained = os.path.join(ROOT, "runs", model, "weights", "best.pt")
    if os.path.isfile(trained) and os.path.getsize(trained) > 0:
        return trained, "trained"

    archived = glob.glob(
        os.path.join(ROOT, "warehouse", "weights", model, "*", "*.pt")
    )
    archived = [path for path in archived if os.path.isfile(path) and os.path.getsize(path) > 0]
    if archived:
        return max(archived, key=os.path.getmtime), "archived"

    checkpoint = PRETRAINED_CHECKPOINTS[model]
    local_checkpoint = os.path.join(ROOT, checkpoint)
    if os.path.isfile(local_checkpoint) and os.path.getsize(local_checkpoint) > 0:
        return local_checkpoint, "pretrained"

    # Ultralytics will download this checkpoint if it is not already cached.
    return checkpoint, "pretrained"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("model", nargs="?", default="yolov11n", choices=sorted(MODELS))
    ap.add_argument("--image", default=None)
    ap.add_argument("--out", default=None, help="save the annotated image to this exact path")
    ap.add_argument("--video", default=None, help="run detection on a video file and save the annotated copy")
    ap.add_argument("--val", action="store_true")
    ap.add_argument("--stream", action="store_true", help="realtime webcam (press q to quit)")
    ap.add_argument("--cam", type=int, default=0, help="camera index (0 = built-in webcam)")
    ap.add_argument("--conf", type=float, default=0.25)
    ap.add_argument("--imgsz", type=int, default=640)
    args = ap.parse_args()

    from ultralytics import YOLO

    weights, source = find_weights(args.model)
    print(f">> using {source} weights: {weights}")

    model = YOLO(weights)

    if args.stream:
        print(f">> streaming camera {args.cam} with {args.model} (conf={args.conf}) — press 'q' in the window to quit")
        for _ in model.predict(
            source=args.cam,
            imgsz=args.imgsz,
            conf=args.conf,
            show=True,
            stream=True,
        ):
            pass
        return 0

    if args.val:
        print(f">> validating {args.model} on the val split ...")
        metrics = model.val(data=DATA_YAML, imgsz=args.imgsz)
        print(">> validation complete")
        return 0

    if args.video:
        if not os.path.isfile(args.video):
            print(f">> video not found: {args.video}")
            return 1
        print(f">> running {args.model} on {args.video} (conf={args.conf}) ...")
        out = args.out or os.path.join(
            ROOT, "runs", f"{args.model}-video",
            os.path.basename(args.video)
        )
        os.makedirs(os.path.dirname(out) or ".", exist_ok=True)
        cap = cv2.VideoCapture(args.video)
        if not cap.isOpened():
            print(f">> cannot open video: {args.video}", file=sys.stderr)
            return 1
        fps = cap.get(cv2.CAP_PROP_FPS)
        width = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
        height = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
        if not fps or fps <= 0:
            fps = 30.0
        if width <= 0 or height <= 0:
            cap.release()
            print(f">> cannot read video dimensions: {args.video}", file=sys.stderr)
            return 1

        fourcc = cv2.VideoWriter_fourcc(*"mp4v")
        writer = cv2.VideoWriter(out, fourcc, fps, (width, height))
        if not writer.isOpened():
            cap.release()
            print(f">> failed to open output video: {out}", file=sys.stderr)
            return 1
        cap.release()

        frame_count = 0
        for result in model.predict(
            source=args.video,
            imgsz=args.imgsz,
            conf=args.conf,
            save=False,
            stream=True,
        ):
            frame_count += 1
            writer.write(result.plot())
        writer.release()
        if frame_count == 0 or not os.path.isfile(out) or os.path.getsize(out) == 0:
            print(f">> video test produced no usable frames: {out}", file=sys.stderr)
            return 1
        print(f">> processed {frame_count} frames")
        print(f">> annotated video saved to {out}")
        return 0

    if args.image:
        if not os.path.isfile(args.image):
            print(f">> image not found: {args.image}")
            return 1
        print(f">> running {args.model} on {args.image} (conf={args.conf}) ...")
        results = model.predict(source=args.image, imgsz=args.imgsz, conf=args.conf, save=False)
        for r in results:
            boxes = r.boxes
            if boxes is None or len(boxes) == 0:
                print(">> no detections")
            else:
                for b in boxes:
                    cls = int(b.cls[0])
                    conf = float(b.conf[0])
                    xyxy = [round(float(v), 1) for v in b.xyxy[0]]
                    print(f"detection: class={cls} conf={conf:.3f} box={xyxy}")

        out = args.out or os.path.join(ROOT, "runs", f"{args.model}-predict", os.path.basename(args.image))
        os.makedirs(os.path.dirname(out) or ".", exist_ok=True)
        if not cv2.imwrite(out, results[0].plot()):
            print(f">> failed to write {out} (unsupported extension?)", file=sys.stderr)
            return 1
        print(f">> annotated image saved to {out}")
        return 0

    ap.print_help()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
