#!/usr/bin/env python3
"""Adopt MAV-VID (HuggingFace parquet) into the shared single-class dataset.

MAV-VID: single class 'drone', bbox = [x, y, w, h] in pixels (COCO-style),
images are embedded JPEG bytes. Run AFTER the parquet shards are downloaded
(scripts/download_mavvid.sh). Idempotent.

Usage:
  .venv-ultralytics/bin/python scripts/adopt_mavvid.py
"""
import glob
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
IMAGES = os.path.join(ROOT, "dataset", "images")
LABELS = os.path.join(ROOT, "dataset", "labels")
SRC = os.path.join(ROOT, "dataset", "downloads", "mavvid")
PREFIX = "mavvid"


def convert_shard(path):
    import polars as pl

    n = 0
    df = pl.read_parquet(path)
    for row in df.iter_rows(named=True):
        iid = row["image_id"]
        dst_img = os.path.join(IMAGES, f"{PREFIX}_{iid}.jpg")
        if os.path.exists(dst_img):
            continue
        img = row["image"]
        data = img.get("bytes") if isinstance(img, dict) else img
        if not data:
            continue
        with open(dst_img, "wb") as f:
            f.write(data)

        w = float(row["width"])
        h = float(row["height"])
        lines = []
        objs = row["objects"]
        if objs is not None:
            for b in (objs.get("bbox") or []):
                x, y, bw, bh = b
                lines.append(f"0 {(x + bw / 2) / w:.6f} {(y + bh / 2) / h:.6f} {bw / w:.6f} {bh / h:.6f}")
        with open(os.path.join(LABELS, f"{PREFIX}_{iid}.txt"), "w") as f:
            f.write("\n".join(lines) + ("\n" if lines else ""))
        n += 1
    return n


def main():
    os.makedirs(IMAGES, exist_ok=True)
    os.makedirs(LABELS, exist_ok=True)
    shards = sorted(glob.glob(os.path.join(SRC, "*.parquet")))
    if not shards:
        print(f"no parquet shards in {SRC} — download them first")
        return 1
    total = 0
    for s in shards:
        total += convert_shard(s)
        print(f"  done {os.path.basename(s)}")
    print(f"adopted {total} MAV-VID images — run: python3 scripts/split_train_valid.py")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
