#!/usr/bin/env python3
"""Adopt an external detection dataset into the shared single-class drone dataset.

Converts one of the common annotation formats to YOLO (`0 x_c y_c w h`, normalized),
copies images into dataset/images/ with a prefix, and drops non-drone boxes so those
images become negatives.

Usage:
  # YOLO format (already normalized 'class x_c y_c w h') — keep class id 0:
  python3 scripts/adopt_dataset.py --format yolo --src /path/ds \
      --images images/train --labels labels/train --prefix myds --class-id 0

  # Pascal VOC XML — keep object named 'drone':
  python3 scripts/adopt_dataset.py --format voc --src /path/ds \
      --images JPEGImages --annotations Annotations --prefix myds --class drone

  # COCO JSON — keep category id 1:
  python3 scripts/adopt_dataset.py --format coco --src /path/ds \
      --images images --annotations instances_train.json --prefix myds --class-id 1

  # (add --class-id for extra classes to ALSO keep; default is only class 0 / 'drone')
"""
import argparse
import json
import os
import shutil
import xml.etree.ElementTree as ET
from collections import defaultdict

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
IMAGES = os.path.join(ROOT, "dataset", "images")
LABELS = os.path.join(ROOT, "dataset", "labels")


def write_label(prefix, base, lines):
    with open(os.path.join(LABELS, f"{prefix}_{base}.txt"), "w") as f:
        f.write("\n".join(lines) + ("\n" if lines else ""))


def copy_image(src_img, prefix, base):
    ext = os.path.splitext(src_img)[1].lower() or ".jpg"
    dst = os.path.join(IMAGES, f"{prefix}_{base}{ext}")
    if os.path.exists(dst):
        return None
    shutil.copy(src_img, dst)
    return dst


def convert_yolo(args):
    n = 0
    for lbl in sorted(os.listdir(args.labels)):
        if not lbl.endswith(".txt"):
            continue
        base = lbl[:-4]
        img = None
        for ext in (".jpg", ".jpeg", ".png", ".bmp"):
            c = os.path.join(args.images, base + ext)
            if os.path.exists(c):
                img = c
                break
        if not img:
            continue
        copy_image(img, args.prefix, base)
        keep = set(args.class_ids or [0])
        lines = []
        with open(os.path.join(args.labels, lbl)) as f:
            for line in f:
                p = line.split()
                if len(p) >= 5 and int(p[0]) in keep:
                    lines.append("0 " + " ".join(p[1:5]))
        write_label(args.prefix, base, lines)
        n += 1
    return n


def convert_voc(args):
    n = 0
    keep = set(args.classes or ["drone"])
    for ann in sorted(os.listdir(args.annotations)):
        if not ann.endswith(".xml"):
            continue
        base = ann[:-4]
        img = None
        for ext in (".jpg", ".jpeg", ".png", ".bmp"):
            c = os.path.join(args.images, base + ext)
            if os.path.exists(c):
                img = c
                break
        if not img:
            continue
        copy_image(img, args.prefix, base)
        root = ET.parse(os.path.join(args.annotations, ann)).getroot()
        w = float(root.findtext("size/width"))
        h = float(root.findtext("size/height"))
        lines = []
        for obj in root.iter("object"):
            if obj.findtext("name") not in keep:
                continue
            b = obj.find("bndbox")
            xmin = float(b.findtext("xmin")); ymin = float(b.findtext("ymin"))
            xmax = float(b.findtext("xmax")); ymax = float(b.findtext("ymax"))
            xc = (xmin + xmax) / 2 / w
            yc = (ymin + ymax) / 2 / h
            bw = (xmax - xmin) / w
            bh = (ymax - ymin) / h
            lines.append(f"0 {xc:.6f} {yc:.6f} {bw:.6f} {bh:.6f}")
        write_label(args.prefix, base, lines)
        n += 1
    return n


def convert_coco(args):
    data = json.load(open(args.annotations))
    keep = set(args.class_ids or [1])
    imgs = {i["id"]: i for i in data["images"]}
    anns = defaultdict(list)
    for a in data["annotations"]:
        anns[a["image_id"]].append(a)
    n = 0
    for img_id, info in imgs.items():
        name = info["file_name"]
        src = os.path.join(args.images, name)
        if not os.path.exists(src):
            continue
        base = os.path.splitext(os.path.basename(name))[0]
        copy_image(src, args.prefix, base)
        W = info.get("width"); H = info.get("height")
        lines = []
        for a in anns[img_id]:
            if a["category_id"] not in keep or not W or not H:
                continue
            x, y, bw, bh = a["bbox"]
            xc = (x + bw / 2) / W
            yc = (y + bh / 2) / H
            lines.append(f"0 {xc:.6f} {yc:.6f} {bw / W:.6f} {bh / H:.6f}")
        write_label(args.prefix, base, lines)
        n += 1
    return n


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--format", required=True, choices=["yolo", "voc", "coco"])
    ap.add_argument("--src", required=True)
    ap.add_argument("--images", required=True)
    ap.add_argument("--labels", default=None, help="YOLO labels dir (yolo only)")
    ap.add_argument("--annotations", default=None, help="VOC xml dir or COCO json")
    ap.add_argument("--prefix", required=True)
    ap.add_argument("--class-id", type=int, action="append", dest="class_ids", default=None)
    ap.add_argument("--class", action="append", dest="classes", default=None)
    args = ap.parse_args()

    args.images = os.path.join(args.src, args.images)
    if args.labels:
        args.labels = os.path.join(args.src, args.labels)
    if args.annotations:
        args.annotations = os.path.join(args.src, args.annotations)

    os.makedirs(IMAGES, exist_ok=True)
    os.makedirs(LABELS, exist_ok=True)

    n = {"yolo": convert_yolo, "voc": convert_voc, "coco": convert_coco}[args.format](args)
    total = sum(1 for f in os.listdir(IMAGES) if f.lower().endswith((".jpg", ".jpeg", ".png")))
    print(f"adopted {n} images from {args.src} (prefix '{args.prefix}')")
    print(f"dataset now has {total} images — run: python3 scripts/split_train_valid.py")


if __name__ == "__main__":
    main()
