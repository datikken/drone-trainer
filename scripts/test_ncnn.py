#!/usr/bin/env python3
"""Run inference with the exported NCNN model (image or webcam).

Usage:
  .venv-ultralytics/bin/python scripts/test_ncnn.py <model> --image IMG
  .venv-ultralytics/bin/python scripts/test_ncnn.py <model> --stream [--conf 0.25]

Run scripts/export_ncnn.py first (or Re-train in the app with the NCNN model
selected) so that runs/<model>/weights/best_ncnn_model/ exists.

NOTE: NCNN inference can segfault on x86 hosts with some YOLO exports
(upstream pnnx issue #293). It is targeted at ARM boards (e.g. Arduino UNO Q),
where the same ncnn runtime does not hit that bug.
"""
import argparse
import os
import sys

import cv2
import numpy as np
import ncnn

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)


def ncnn_dir(model):
    d = os.path.join(ROOT, "runs", model, "weights", "best_ncnn_model")
    return d if os.path.isdir(d) else None


def letterbox(img, size=(640, 640), color=(114, 114, 114)):
    h, w = img.shape[:2]
    r = min(size[0] / w, size[1] / h)
    nw, nh = int(round(w * r)), int(round(h * r))
    resized = cv2.resize(img, (nw, nh))
    dw = (size[0] - nw) / 2
    dh = (size[1] - nh) / 2
    top = int(round(dh - 0.1))
    bottom = int(round(dh + 0.1))
    left = int(round(dw - 0.1))
    right = int(round(dw + 0.1))
    padded = cv2.copyMakeBorder(resized, top, bottom, left, right, cv2.BORDER_CONSTANT, value=color)
    return padded, r, left, top


def nms(boxes, scores, iou_thresh):
    order = scores.argsort()[::-1]
    keep = []
    while order.size > 0:
        i = order[0]
        keep.append(i)
        if order.size == 1:
            break
        xx1 = np.maximum(boxes[i, 0], boxes[order[1:], 0])
        yy1 = np.maximum(boxes[i, 1], boxes[order[1:], 1])
        xx2 = np.minimum(boxes[i, 2], boxes[order[1:], 2])
        yy2 = np.minimum(boxes[i, 3], boxes[order[1:], 3])
        w = np.maximum(0.0, xx2 - xx1)
        h = np.maximum(0.0, yy2 - yy1)
        inter = w * h
        area = (boxes[i, 2] - boxes[i, 0]) * (boxes[i, 3] - boxes[i, 1])
        area_rest = (boxes[order[1:], 2] - boxes[order[1:], 0]) * (boxes[order[1:], 3] - boxes[order[1:], 1])
        iou = inter / np.maximum(1e-6, area + area_rest - inter)
        order = order[np.where(iou <= iou_thresh)[0] + 1]
    return keep


def load_net(model_dir):
    net = ncnn.Net()
    if net.load_param(os.path.join(model_dir, "model.ncnn.param")) != 0:
        raise RuntimeError("failed to load ncnn param")
    if net.load_model(os.path.join(model_dir, "model.ncnn.bin")) != 0:
        raise RuntimeError("failed to load ncnn bin")
    return net


def detect(net, img0, conf, iou=0.45):
    h0, w0 = img0.shape[:2]
    im, ratio, left, top = letterbox(img0)
    # YOLO preprocess: BGR->RGB, /255 (no mean/std)
    blob = im[:, :, ::-1].astype(np.float32) / 255.0

    ex = net.create_extractor()
    ex.input("in0", ncnn.Mat(blob))
    _, out = ex.extract("out0")

    arr = np.array(out)
    if arr.ndim == 3:
        arr = arr[:, :, 0]
    # arr is (4+nc, N) -> transpose to (N, 4+nc)
    pred = arr.T
    boxes = pred[:, :4]          # cx, cy, w, h in 640-space
    scores = pred[:, 4:]         # (N, nc)

    confs = scores.max(axis=1)
    keep = np.where(confs > conf)[0]
    boxes = boxes[keep]
    confs = confs[keep]

    if len(boxes) == 0:
        return []

    xyxy = np.empty_like(boxes)
    xyxy[:, 0] = boxes[:, 0] - boxes[:, 2] / 2
    xyxy[:, 1] = boxes[:, 1] - boxes[:, 3] / 2
    xyxy[:, 2] = boxes[:, 0] + boxes[:, 2] / 2
    xyxy[:, 3] = boxes[:, 1] + boxes[:, 3] / 2

    idx = nms(xyxy, confs, iou)
    results = []
    for i in idx:
        x1 = (xyxy[i, 0] - left) / ratio
        y1 = (xyxy[i, 1] - top) / ratio
        x2 = (xyxy[i, 2] - left) / ratio
        y2 = (xyxy[i, 3] - top) / ratio
        x1 = max(0, min(w0, x1)); y1 = max(0, min(h0, y1))
        x2 = max(0, min(w0, x2)); y2 = max(0, min(h0, y2))
        results.append((int(x1), int(y1), int(x2), int(y2), float(confs[i])))
    return results


def draw(img, results):
    for x1, y1, x2, y2, c in results:
        cv2.rectangle(img, (x1, y1), (x2, y2), (0, 0, 255), 2)
        cv2.putText(img, f"drone {c:.2f}", (x1, max(0, y1 - 4)),
                    cv2.FONT_HERSHEY_SIMPLEX, 0.5, (0, 0, 255), 1)
    return img


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("model", nargs="?", default="yolov11n")
    ap.add_argument("--image", default=None)
    ap.add_argument("--stream", action="store_true")
    ap.add_argument("--cam", type=int, default=0)
    ap.add_argument("--conf", type=float, default=0.25)
    args = ap.parse_args()

    d = ncnn_dir(args.model)
    if not d:
        print(f">> no NCNN model at runs/{args.model}/weights/best_ncnn_model — run export first", file=sys.stderr)
        return 1

    net = load_net(d)

    if args.stream:
        cap = cv2.VideoCapture(args.cam)
        if not cap.isOpened():
            print(">> cannot open camera", file=sys.stderr)
            return 1
        print(f">> streaming camera {args.cam} with NCNN (conf={args.conf}) — press 'q' to quit")
        while True:
            ok, frame = cap.read()
            if not ok:
                break
            results = detect(net, frame, args.conf)
            draw(frame, results)
            cv2.imshow("NCNN", frame)
            if cv2.waitKey(1) & 0xFF == ord("q"):
                break
        cap.release()
        cv2.destroyAllWindows()
        return 0

    if args.image:
        img = cv2.imread(args.image)
        if img is None:
            print(f">> cannot read image {args.image}", file=sys.stderr)
            return 1
        results = detect(net, img, args.conf)
        for r in results:
            print(f"detection: box=({r[0]},{r[1]},{r[2]},{r[3]}) conf={r[4]:.3f}")
        if not results:
            print(">> no detections")
        draw(img, results)
        out = os.path.join(ROOT, "runs", f"{args.model}-ncnn", os.path.basename(args.image))
        os.makedirs(os.path.dirname(out), exist_ok=True)
        cv2.imwrite(out, img)
        print(f">> annotated image saved to {out}")
        return 0

    ap.print_help()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
