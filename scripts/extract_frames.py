#!/usr/bin/env python3
"""Extract sampled frames from a video into the dataset images directory.

Prints each saved frame's absolute path on stdout (one per line) so the caller
can queue them for labeling. A summary line is printed to stderr.

Usage:
  .venv-ultralytics/bin/python scripts/extract_frames.py VIDEO OUT_DIR \
      --stem PREFIX --every 30 --max 120
"""
import argparse
import os
import sys


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("video")
    ap.add_argument("out_dir")
    ap.add_argument("--stem", default="video", help="filename prefix for extracted frames")
    ap.add_argument("--every", type=int, default=30, help="sample one frame every N frames")
    ap.add_argument("--max", dest="max_frames", type=int, default=120, help="cap on number of frames")
    args = ap.parse_args()

    if not os.path.isfile(args.video):
        print(f">> video not found: {args.video}", file=sys.stderr)
        return 1

    import cv2

    cap = cv2.VideoCapture(args.video)
    if not cap.isOpened():
        print(f">> cannot open video: {args.video}", file=sys.stderr)
        return 1

    step = max(1, args.every)
    os.makedirs(args.out_dir, exist_ok=True)

    saved = 0
    idx = 0
    while True:
        ret, frame = cap.read()
        if not ret:
            break
        if idx % step == 0:
            path = os.path.join(args.out_dir, f"{args.stem}_{idx:06d}.jpg")
            if cv2.imwrite(path, frame):
                print(path)
                saved += 1
                if saved >= args.max_frames:
                    break
        idx += 1
    cap.release()

    print(f">> extracted {saved} frame(s) from {os.path.basename(args.video)}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
