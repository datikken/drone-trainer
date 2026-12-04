#!/usr/bin/env python3
"""Integrate downloaded drone datasets into the shared single-class dataset.

Sources (already downloaded into dataset/):
  - DUT Anti-UAV        (VOC XML, class "UAV")  -> class 0 = drone
  - Drone-vs-Bird YOLO  (0 drone, 1 bird, 2 airplane, 3 helicopter)
        -> keep only class 0 (drone); images whose only objects are
           bird/airplane/helicopter become empty-label NEGATIVES.

Everything is merged into dataset/images + dataset/labels with a unique prefix
(dut_ / dvb_) so nothing collides. Idempotent — re-running skips what's present.
"""
import os
import shutil
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
DATASET = os.path.join(ROOT, "dataset")
IMAGES = os.path.join(DATASET, "images")
LABELS = os.path.join(DATASET, "labels")
DUT = os.path.join(DATASET, "dut-anti-uav")
DVB = os.path.join(DATASET, "drone-vs-bird", "ds_0012-yolo")


def voc_to_yolo(xml_path):
    """Pascal VOC XML -> YOLO '0 x_c y_c w h' lines (normalized), UAV class only."""
    root = ET.parse(xml_path).getroot()
    w = float(root.findtext("size/width"))
    h = float(root.findtext("size/height"))
    lines = []
    for obj in root.iter("object"):
        if obj.findtext("name") != "UAV":
            continue
        b = obj.find("bndbox")
        xmin = float(b.findtext("xmin")); ymin = float(b.findtext("ymin"))
        xmax = float(b.findtext("xmax")); ymax = float(b.findtext("ymax"))
        xc = (xmin + xmax) / 2.0 / w
        yc = (ymin + ymax) / 2.0 / h
        bw = (xmax - xmin) / w
        bh = (ymax - ymin) / h
        lines.append(f"0 {xc:.6f} {yc:.6f} {bw:.6f} {bh:.6f}")
    return lines


def integrate_dut():
    n = 0
    for split in ("train", "val"):
        img_dir = os.path.join(DUT, split, "img")
        xml_dir = os.path.join(DUT, split, "xml")
        if not os.path.isdir(xml_dir):
            continue
        for xml in sorted(os.listdir(xml_dir)):
            if not xml.endswith(".xml"):
                continue
            base = xml[:-4]
            src_img = os.path.join(img_dir, base + ".jpg")
            if not os.path.exists(src_img):
                continue
            dst_img = os.path.join(IMAGES, f"dut_{split}_{base}.jpg")
            if os.path.exists(dst_img):
                continue
            shutil.copy(src_img, dst_img)
            lines = voc_to_yolo(os.path.join(xml_dir, xml))
            with open(os.path.join(LABELS, f"dut_{split}_{base}.txt"), "w") as f:
                f.write("\n".join(lines) + ("\n" if lines else ""))
            n += 1
    return n


def integrate_dvb():
    n = 0
    for split in ("train", "val"):
        img_dir = os.path.join(DVB, "images", split)
        lbl_dir = os.path.join(DVB, "labels", split)
        if not os.path.isdir(lbl_dir):
            continue
        for lbl in sorted(os.listdir(lbl_dir)):
            if not lbl.endswith(".txt"):
                continue
            base = lbl[:-4]
            src_img = os.path.join(img_dir, base + ".jpg")
            if not os.path.exists(src_img):
                continue
            dst_img = os.path.join(IMAGES, f"dvb_{base}.jpg")
            if os.path.exists(dst_img):
                continue
            shutil.copy(src_img, dst_img)
            # keep only class 0 (drone); drop bird/airplane/helicopter boxes
            kept = []
            with open(os.path.join(lbl_dir, lbl)) as f:
                for line in f:
                    p = line.split()
                    if len(p) >= 5 and p[0] == "0":
                        kept.append(" ".join(p[:5]))
            with open(os.path.join(LABELS, f"dvb_{base}.txt"), "w") as f:
                f.write("\n".join(kept) + ("\n" if kept else ""))
            n += 1
    return n


def main():
    os.makedirs(IMAGES, exist_ok=True)
    os.makedirs(LABELS, exist_ok=True)
    a = integrate_dut()
    b = integrate_dvb()
    img = sum(1 for f in os.listdir(IMAGES) if f.lower().endswith((".jpg", ".jpeg", ".png")))
    empty = sum(1 for f in os.listdir(LABELS)
                if f.endswith(".txt") and os.path.getsize(os.path.join(LABELS, f)) == 0)
    print(f"integrated: DUT={a} images, DVB={b} images")
    print(f"dataset totals: {img} images, {empty} negatives (empty labels)")


if __name__ == "__main__":
    main()
