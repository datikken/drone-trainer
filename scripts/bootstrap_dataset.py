#!/usr/bin/env python3
"""Bootstrap the drone-detection dataset from HuggingFace.

Source: https://huggingface.co/datasets/kc34251/Drone-Detection
  (courtesy of the Kaggle "Drone Dataset (UAV)").

The dataset is already single-class (0 = drone) YOLO format with normalized
[x_center y_center width height] labels — identical to Darknet's expected
format, so no coordinate conversion is needed.

Downloads images/*.jpg and labels/*.txt into ../dataset/ using parallel HTTP
with retries and resume (skips files already present and non-empty).
"""
import json
import os
import sys
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed

REPO = "kc34251/Drone-Detection"
SUB = "drone_dataset_yolo/dataset_txt"
API_URL = f"https://huggingface.co/api/datasets/{REPO}"
RAW_URL = f"https://huggingface.co/datasets/{REPO}/resolve/main"

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
IMAGES = os.path.join(ROOT, "dataset", "images")
LABELS = os.path.join(ROOT, "dataset", "labels")
IMG_EXTS = (".jpg", ".jpeg", ".png", ".bmp")


def fetch_file_list():
    req = urllib.request.Request(API_URL, headers={"User-Agent": "drone-trainer"})
    with urllib.request.urlopen(req, timeout=60) as r:
        data = json.load(r)
    rows = []
    for s in data.get("siblings", []):
        p = s.get("rfilename", "")
        if not p.startswith(SUB + "/"):
            continue
        name = os.path.basename(p)
        ext = os.path.splitext(name)[1].lower()
        if ext in IMG_EXTS:
            kind = "images"
        elif ext == ".txt":
            kind = "labels"
        else:
            continue
        rows.append((kind, name, f"{RAW_URL}/{p}"))
    return rows


def download_one(kind, name, url):
    dest = os.path.join(ROOT, "dataset", kind, name)
    if os.path.exists(dest) and os.path.getsize(dest) > 0:
        return (name, "skip")
    part = dest + ".part"
    for attempt in range(3):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "drone-trainer"})
            with urllib.request.urlopen(req, timeout=120) as r, open(part, "wb") as f:
                f.write(r.read())
            os.replace(part, dest)
            return (name, "ok")
        except Exception as e:  # noqa: BLE001
            if attempt == 2:
                return (name, f"error: {e}")
    return (name, "error")


def main():
    os.makedirs(IMAGES, exist_ok=True)
    os.makedirs(LABELS, exist_ok=True)

    print("[1/3] Fetching file list from HuggingFace...", flush=True)
    rows = fetch_file_list()
    print(f"       {len(rows)} files to download", flush=True)

    print("[2/3] Downloading (8 parallel workers)...", flush=True)
    ok = skip = 0
    errors = []
    with ThreadPoolExecutor(max_workers=8) as ex:
        futures = [ex.submit(download_one, k, n, u) for (k, n, u) in rows]
        for fut in as_completed(futures):
            name, status = fut.result()
            if status == "ok":
                ok += 1
            elif status == "skip":
                skip += 1
            else:
                errors.append(f"{name}: {status}")
            done = ok + skip + len(errors)
            if done % 200 == 0:
                print(f"       {done}/{len(rows)} ...", flush=True)

    print(f"[3/3] done: {ok} downloaded, {skip} already present, "
          f"{len(errors)} failed", flush=True)
    for e in errors[:20]:
        print("       FAILED:", e, flush=True)
    n_img = len([f for f in os.listdir(IMAGES) if f.lower().endswith(IMG_EXTS)])
    n_lbl = len([f for f in os.listdir(LABELS) if f.endswith(".txt")])
    print(f"       images={n_img}  labels={n_lbl}", flush=True)
    sys.exit(1 if errors else 0)


if __name__ == "__main__":
    main()
