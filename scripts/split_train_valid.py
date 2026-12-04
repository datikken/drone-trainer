#!/usr/bin/env python3
"""Split dataset/images into train.txt / valid.txt for Darknet.

Images without a label get an empty .txt (treated as a background/negative
sample). Split is deterministic (fixed seed) and 80/20 by default.
"""
import os
import random
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
IMG = os.path.join(ROOT, "dataset", "images")
LBL = os.path.join(ROOT, "dataset", "labels")
TRAIN = os.path.join(ROOT, "dataset", "train.txt")
VALID = os.path.join(ROOT, "dataset", "valid.txt")
IMG_EXTS = (".jpg", ".jpeg", ".png", ".bmp")

VAL_RATIO = float(os.environ.get("VAL_RATIO", "0.2"))
SEED = int(os.environ.get("SEED", "42"))


def main():
    imgs = sorted(f for f in os.listdir(IMG) if f.lower().endswith(IMG_EXTS))
    if not imgs:
        print("No images found in", IMG, file=sys.stderr)
        sys.exit(1)

    for name in imgs:
        lbl = os.path.splitext(name)[0] + ".txt"
        lp = os.path.join(LBL, lbl)
        if not os.path.exists(lp):
            open(lp, "w").close()

    random.seed(SEED)
    random.shuffle(imgs)
    nval = max(1, int(len(imgs) * VAL_RATIO))
    valid, train = imgs[:nval], imgs[nval:]

    with open(TRAIN, "w") as f:
        for n in train:
            f.write(os.path.join(IMG, n) + "\n")
    with open(VALID, "w") as f:
        for n in valid:
            f.write(os.path.join(IMG, n) + "\n")

    print(f"images={len(imgs)}  train={len(train)}  valid={len(valid)}")


if __name__ == "__main__":
    main()
