# Drone Trainer

A desktop app + CLI pipeline to **fine-tune a drone detector** on your RTX 5050 and
**test it live** (image, validation metrics, or realtime webcam with highlighted
boxes). It bundles two training engines behind one dataset.

| Engine | Models | Notes |
|---|---|---|
| **Darknet** (native C, GPU) | `yolov3-tiny` | your existing `darknet` build |
| **Ultralytics** (Python, GPU) | `yolov5n/s`, `yolov8n/s`, `yolov10n`, `yolov11n/s`, `yolov12n/s` | modern YOLO, recommended |

Both consume the **same** normalized YOLO dataset (`class x_center y_center width height`).

---

## 1. Running the app (the interface)

There are three ways to launch the GUI — pick any:

| How | Command / action |
|---|---|
| **App launcher** (recommended) | Open your launcher, search **"Drone Trainer"** and click it |
| **Terminal, installed** | `drone-trainer` |
| **Terminal, from source** | `cd /home/kintoki/Documents/drone-trainer && ./run-app.sh` (or `cd app && ./gradlew run`) |

The app is installed as a self-contained bundle at
`~/.local/share/drone-trainer/` (native launcher + bundled JVM), with a `.desktop`
entry at `~/.local/share/applications/drone-trainer.desktop` and a `drone-trainer`
symlink in `~/.local/bin` (on your `$PATH`).

> The installed app still reads/writes the project data directory
> `/home/kintoki/Documents/drone-trainer/` (dataset, models, scripts, venv).

### Rebuilding / reinstalling the launcher after code changes

```bash
cd /home/kintoki/Documents/drone-trainer/app
.gradle-dist/../gradle-8.10.2/bin/gradle createDistributable   # rebuilds the bundle
# (re)install it:
rm -rf ~/.local/share/drone-trainer
cp -r build/compose/binaries/main/app/drone-trainer ~/.local/share/drone-trainer
ln -sf ~/.local/share/drone-trainer/bin/drone-trainer ~/.local/bin/drone-trainer
```

---

## 2. Using the interface

The window has, top to bottom:

1. **Model selector** — a dropdown to switch YOLO version / engine.
2. **Re-train** — runs full training for the selected model, streaming output into the log pane.
3. **Drop zone** — drag image files here to add them to the dataset (or **Browse images…**).
4. **dataset counter** — live count of `images / labels`.
5. **Test row**:
   - **Test image…** — run the trained model on one image (opens a file picker).
   - **Validate (mAP)** — score the model on the validation split.
   - **Realtime (webcam)** — live camera detection with highlighted boxes (press `q` in the camera window to quit).
6. **Log pane** — live stdout/stderr of whichever command is running.

**Typical workflow:** drop images → pick model → **Re-train** → **Test image…** / **Validate (mAP)** / **Realtime (webcam)**.

---

## 3. Command-line usage (everything)

All commands run from the project root: `cd /home/kintoki/Documents/drone-trainer`.

### 3.1 Dataset

```bash
# (re)bootstrap the labeled drone dataset from HuggingFace (already done once)
python3 scripts/bootstrap_dataset.py

# integrate the extra public datasets (already done once): DUT Anti-UAV + Drone-vs-Bird
python3 scripts/integrate_datasets.py

# (re)split into train.txt / valid.txt (80/20, deterministic). Do this after adding images.
python3 scripts/split_train_valid.py
# optional knobs: VAL_RATIO=0.2 SEED=42 python3 scripts/split_train_valid.py
```

The dataset now combines **five** sources (53,498 images, ~4,600 negatives):

| Source | Images | Notes |
|---|---|---|
| `kc34251/Drone-Detection` (Kaggle Drone-UAV) | 1,359 | original bootstrap, single-class drone |
| **DUT Anti-UAV** (IEEE-TITS) | 7,800 | real RGB drones, VOC-XML → converted |
| **Drone-vs-Bird** (synthetic) | 9,950 | drone kept; **bird/airplane/helicopter → negative** |
| **Det-Fly** (air-to-air) | 1,000 | partial HF mirror (full set is ~13k on OneDrive/Baidu) |
| **MAV-VID** (IEEE Access) | 33,389 | 1920×1080, parquet → converted |

> **Training auto-refreshes the split.** Both `train.sh` and `train_ultralytics.py`
> re-run `split_train_valid.py` before training, so any newly-added/adopted images
> are picked up automatically — you never have to run the split manually.

The negatives are what fix the "detects me as a drone" false-positive — the model now
sees plenty of non-drone examples. Raw zips live in `dataset/downloads/`, source trees in
`dataset/dut-anti-uav/` and `dataset/drone-vs-bird/`.

Images live in `dataset/images/`, labels in `dataset/labels/`. Adding an image with
**no** label makes it a *negative* ("no drone here"); to make it a *positive*, write
`dataset/labels/<same-name>.txt` containing one line per drone:
`0 <x_center> <y_center> <width> <height>` (all normalized 0–1).

### 3.2 Train

```bash
# Darknet (yolov3-tiny) — ~2.5 h at 6000 iters; weights -> backup/yolov3-tiny-drone_final.weights
./scripts/train.sh yolov3-tiny
# quick smoke test (tiny budget):
MAX_BATCHES=100 ./scripts/train.sh yolov3-tiny

# Ultralytics (recommended) — model -> runs/<model>/weights/best.pt
.venv-ultralytics/bin/python scripts/train_ultralytics.py yolov11n --epochs 100
.venv-ultralytics/bin/python scripts/train_ultralytics.py yolov11n --epochs 100 --imgsz 640 --batch 16
# any model id from: yolov5n yolov5s yolov8n yolov8s yolov10n yolov11n yolov11s yolov12n yolov12s
```

### 3.3 Test

```bash
# ---- Darknet ----
./scripts/test.sh yolov3-tiny /path/to/image.jpg    # detect on one image -> darknet/predictions.jpg
./scripts/test.sh yolov3-tiny --map                  # run model over the valid set (writes darknet/results/)
./scripts/test.sh yolov3-tiny --stream               # realtime webcam (q to quit); CAM=0 THRESH=0.25

# ---- Ultralytics ----
.venv-ultralytics/bin/python scripts/test_ultralytics.py yolov11n --image /path/to/image.jpg
.venv-ultralytics/bin/python scripts/test_ultralytics.py yolov11n --val
.venv-ultralytics/bin/python scripts/test_ultralytics.py yolov11n --stream [--cam 0] [--conf 0.25]
```

### 3.4 Environment knobs

| Variable | Applies to | Default | Meaning |
|---|---|---|---|
| `MAX_BATCHES` | Darknet train | (cfg value) | override `max_batches` for a quick run |
| `CAM` | Darknet stream | `0` | camera index (`0` = built-in ASUS webcam) |
| `THRESH` | Darknet stream | `0.25` | confidence threshold |
| `VAL_RATIO` | split | `0.2` | validation fraction |
| `SEED` | split | `42` | shuffle seed |

Ultralytics equivalents are CLI flags: `--cam`, `--conf`, `--epochs`, `--imgsz`, `--batch`.

---

## 4. Adopting a new dataset (the pipeline)

Every dataset must end up as `dataset/images/<name>.jpg` + `dataset/labels/<name>.txt`,
single class `0 = drone`, normalized `0 x_center y_center width height` (all 0–1). Any
object that is **not** a drone is dropped, so images whose only objects are non-drone
become **negatives** ("no drone here").

1. **Download + extract** the dataset anywhere (e.g. `dataset/downloads/`).
2. **Identify the annotation format** by looking at the files:
   - `.txt` files next to images → **YOLO**
   - `.xml` files (Pascal VOC) → **VOC**
   - one `*.json` with `images` + `annotations` → **COCO**
   - `.parquet` → **parquet** (see MAV-VID)
3. **Run the adopter** — it copies images, converts boxes, drops non-drone classes:

   ```bash
   # YOLO — keep class id 0:
   python3 scripts/adopt_dataset.py --format yolo --src /path/to/ds \
       --images images --labels labels --prefix myds --class-id 0

   # VOC — keep object named "UAV" (or "drone"):
   python3 scripts/adopt_dataset.py --format voc --src /path/to/ds \
       --images JPEGImages --annotations Annotations --prefix myds --class UAV

   # COCO — keep category id 1:
   python3 scripts/adopt_dataset.py --format coco --src /path/to/ds \
       --images images --annotations instances.json --prefix myds --class-id 1
   ```

4. **Re-split** (or skip — training auto-splits):

   ```bash
   python3 scripts/split_train_valid.py
   ```

5. **Re-train** (see next section).

**Class mapping:** `--class-id 0` / `--class UAV` / `--class drone` selects what becomes
the single `drone` class; every other box is dropped. Always give a unique `--prefix`
per dataset to avoid filename collisions.

**Special formats:**
- MAV-VID parquet → `.venv-ultralytics/bin/python scripts/adopt_mavvid.py`
- other parquet / custom → copy the pattern in `adopt_mavvid.py` (read rows → save image
  bytes + write `0 x_c y_c w_h`).

---

## 5. Retraining properly

Training **auto-refreshes the split**, so the only step is re-running train. Recommended flow:

1. **Smoke test** (1 epoch) to catch data problems fast:

   ```bash
   .venv-ultralytics/bin/python scripts/train_ultralytics.py yolov11n --epochs 1
   ```

2. **Real run** (Ultralytics, recommended):

   ```bash
   .venv-ultralytics/bin/python scripts/train_ultralytics.py yolov11n --epochs 100 --imgsz 640 --batch 16
   ```

   Model → `runs/yolov11n/weights/best.pt`.

3. **Check metrics** in the log or `runs/yolov11n/results.csv` — watch `mAP50` and
   `mAP50-95`. If they plateau before `--epochs`, lower the epoch count next time.

4. **Test it**:

   ```bash
   .venv-ultralytics/bin/python scripts/test_ultralytics.py yolov11n --val     # mAP
   .venv-ultralytics/bin/python scripts/test_ultralytics.py yolov11n --stream  # webcam (q to quit)
   ```

   Raise `--conf` (e.g. `0.5`) if the webcam draws too many false boxes.

**Darknet instead:** `./scripts/train.sh yolov3-tiny` (also auto-splits; weights →
`backup/yolov3-tiny-drone_final.weights`), then
`./scripts/test.sh yolov3-tiny --stream` / `--map`.

**What re-train does under the hood:** regenerates `train.txt` / `valid.txt`, then trains
the selected model on the current full dataset and writes a fresh `best.pt` /
`_final.weights`. So the loop is simply: **add images → re-train → test**.

---

## 6. Camera selection

Only the built-in **ASUS FHD webcam** is present (`/dev/video0` and `/dev/video1` are
the same physical camera). Defaults to index `0`.

- Ultralytics: `--cam N`
- Darknet: `CAM=N ./scripts/test.sh yolov3-tiny --stream`

If you plug in an **external camera**, list devices with `v4l2-ctl --list-devices` and
pass the matching index.

> Darknet realtime requires a one-time OpenCV setup (its binary has no OpenCV):
> `sudo pacman -S --needed opencv cudnn` then
> `cd /home/kintoki/Documents/darknet && bash webcam_detect.sh`.
> Ultralytics realtime works out of the box.

---

## 7. Project layout

```
drone-trainer/
├── app/                    Kotlin Compose Desktop app (source + gradle build)
├── dataset/{images,labels,train.txt,valid.txt}
├── cfg/{obj.names,obj.data,data.yaml,yolov3-tiny-drone.cfg}
├── scripts/{bootstrap_dataset,integrate_datasets,adopt_dataset,adopt_mavvid,split_train_valid,train,train_ultralytics,test,test_ultralytics}
├── backup/                 Darknet trained weights
├── runs/                   Ultralytics training runs + predictions
├── .venv-ultralytics/      Python 3.11 venv (torch + ultralytics)
└── README.md
```

---

## 8. Notes / caveats

- **Dataset source:** bootstrapped from
  [HuggingFace `kc34251/Drone-Detection`](https://huggingface.co/datasets/kc34251/Drone-Detection)
  (single class `drone`, normalized YOLO format), then expanded with **DUT Anti-UAV**
  ([`DestinyLove/DUT-Anti-UAV`](https://huggingface.co/datasets/DestinyLove/DUT-Anti-UAV))
  and **Drone-vs-Bird** ([`athkot/drone-vs-bird-synthetic-10k`](https://huggingface.co/datasets/athkot/drone-vs-bird-synthetic-10k)).
- **GPU darknet binary** at `/home/kintoki/Documents/darknet/darknet` was built with
  CUDA 13.4 / `sm_120`. Don't re-run `make` there (its Makefile is reset to `GPU=0`
  and would overwrite it with a slow CPU build).
- **Darknet (pjreddie) has no `detector map`** — `test.sh --map` uses `detector valid`,
  which runs the valid split and dumps detections to `darknet/results/`. For clean
  mAP numbers use the Ultralytics **Validate** button / `--val`.
- **App drag-and-drop** uses Compose's `onExternalDrag` (deprecated in Compose 1.7.3;
  its `Modifier.dragAndDropTarget` replacement isn't fully wired for desktop yet). It
  works and is suppressed; migrate on a Compose upgrade.
- **First Ultralytics train/val** downloads the model weights (a few MB) on demand.
