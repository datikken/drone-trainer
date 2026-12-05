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
> `/home/kintoki/Documents/drone-trainer/` (warehouse, dataset, models, scripts, venv).

### Rebuilding / reinstalling the launcher after code changes

```bash
cd /home/kintoki/Documents/drone-trainer/app
../.gradle-dist/gradle-8.10.2/bin/gradle createDistributable   # rebuilds the bundle
# (re)install it:
rm -rf ~/.local/share/drone-trainer
cp -r build/compose/binaries/main/app/drone-trainer ~/.local/share/drone-trainer
ln -sfn ~/.local/share/drone-trainer/bin/drone-trainer ~/.local/bin/drone-trainer
```

### Fresh machine install / repair

`install.sh` provisions everything the pipeline needs, and is safe to re-run:

```bash
cd /home/kintoki/Documents/drone-trainer
./install.sh
```

It performs these steps and prints a summary at the end:

1. creates `.venv-ultralytics` with Python 3.12 via `uv` (installs `uv` user-locally
   if it is missing);
2. installs **CUDA 12.8 PyTorch** (Blackwell / RTX 50-series) with
   Ultralytics, OpenCV and the ONNX export tooling — use `--cpu` for a machine
   without an NVIDIA GPU;
3. verifies CUDA, camera devices, OpenCV video decoding and the OpenCV window
   libraries, then pre-downloads the six base YOLO checkpoints the app offers;
4. downloads a JDK 21 and Gradle into `.gradle-dist` only when they are missing;
5. rebuilds the Compose bundle and reinstalls the `~/.local/share/drone-trainer`
   launcher, the `drone-trainer` symlink and the desktop entry.

Useful flags:

| Flag | Effect |
|---|---|
| `--skip-app` | Python environment only |
| `--skip-python` | rebuild/reinstall the app only |
| `--skip-weights` | do not pre-download checkpoints |
| `--no-launcher` | build the bundle but keep the existing launcher |
| `--force` | recreate the venv and reinstall PyTorch |
| `--reinstall-torch` | reinstall just PyTorch (fix a broken CUDA build) |

`TORCH_INDEX_URL` overrides the wheel index. A full log is written to
`install.log`.

**Darknet is optional** and not installed by `install.sh`: the yolov3-tiny engine
expects your existing build at `/home/kintoki/Documents/darknet`. The default
Ultralytics models need only the Python environment. **Test image…** and
**Validate** also need a trained checkpoint at `runs/<model>/weights/best.pt`, so
press **Re-train** once before testing.

---

## 2. Using the interface

The window is a **Material 3** Compose Desktop UI that reflows as you resize it:

| Window width | Layout |
|---|---|
| **< 600 dp** (compact) | one scrolling column of cards; the log is pinned underneath |
| **600–979 dp** (medium) | same column with roomier cards and a taller log |
| **≥ 980 dp** (expanded) | controls in a fixed left pane, the log fills the right pane |

It opens at 1280×840 dp (shrunk to fit smaller monitors; minimum 440×520 dp), follows the system
light/dark theme on first launch, and remembers your theme toggle afterwards.
All colours come from the Material 3 colour scheme, so everything stays legible
in both themes. Long panes get a desktop scrollbar; button rows wrap instead of
clipping when the window gets narrow.

### Window chrome

1. **Top bar** — drone mark + title, **warehouse** button, **dataset manager** button, light/dark toggle.
2. **Status strip** — the current run state, the selected model/backend, and a
   **Stop** button while a process is running. A thin progress line appears
   below it during a run.
3. **Cards**:
   - **Model & training** — model dropdown and **Re-train** (regenerates the split,
     trains, writes fresh weights).
   - **Dataset** — the active dataset name, drop zone / **Browse files…** (opens
     the in-app picker), live image & label counters, an “awaiting label”
     counter, **Manage images** and **Warehouse** buttons.
   - **Evaluate** — **Test image…**, **Test video…**, **Validate (mAP)**, **Realtime (webcam)** and
     the confidence-threshold slider.
   - **Export** — format picker and **Export** (Ultralytics models only).
4. **Session log** — streams stdout/stderr of whichever command is running; newest
   output stays in view, with **Copy** and **Clear**.

**Typical workflow:** drop images → pick model → **Re-train** → **Test image…** / **Test video…** /
**Validate (mAP)** / **Realtime (webcam)**.

### Keyboard

- `Esc` — close the topmost overlay, or leave the dataset manager
- `Ctrl+D` — switch between the workbench and the dataset manager
- `Ctrl+Shift+D` — open the warehouse (datasets & weights)
- `Ctrl+T` — toggle light/dark theme

### Dataset manager (`Manage images`)

Opens as a full-window screen (not a dialog) over the active dataset's
`images/` + `labels/`. Its title shows the dataset name and the top-bar house
icon opens the warehouse; the back arrow returns to the warehouse when it was
opened from there. It scans on a background thread, so the window stays responsive.
After a label edit it re-reads **only that one image's label** and recomputes the
counters from the in-memory list; the full directory scan happens only when the
manager opens, files are added, a dataset script runs, or you press Refresh.

| Control | What it does |
|---|---|
| Stats strip | totals, train/val split, drone vs background counts, unlabeled count, boxes |
| Filter chips | **All** / **Drone** / **Background** / **Unlabeled** (with live counts) |
| Search box | filter by filename; changing filter or query returns to page 1 |
| **Add images…** | copy images in as *unlabeled*; the main screen then asks has-drone? |
| **Import HuggingFace** / **Integrate DUT/DVB** / **Re-split** / **Clean orphans** | run the matching script; on narrow windows they collapse into **More scripts ▾** |
| **Esc** or the back arrow | return to the workbench |

The grid is fully lazy and adaptive: every matching image lives in one grid that
scrolls continuously (no pagination), tiles narrow on small windows, and the
column count grows from two to eight as the window widens. Each card shows a
thumbnail **with the stored box drawn over it**, the train/val tag and the label
status:

- **Edit** — reopens the box editor with the existing box pre-loaded.
- **No drone** — turns the image into a negative; asks first when it would erase a box.
- **Delete** — deletes the image and its label; always asks first.

Actions wrap into icon-only buttons on narrow tiles and labelled buttons on wide
ones.

Unlabeled images are not seen by training until they get a label (even an empty one), so
the **Unlabeled** filter is the queue of images still waiting for a decision.

### Labeling overlays

- **Has-drone?** — shows the image and asks *No drone* / *Yes — annotate*.
- **Box editor** — drag a box over the image, **Reset box** to start over, then
  **Save box**. The box is stored in normalized YOLO coordinates. It scales the
  preview to whatever space the window gives it and pre-loads an existing label.
- **Confirmation** — destructive actions ask first, in a Material dialog-style
  overlay with the destructive action in the error colour.

`Esc` closes the topmost overlay (or leaves the dataset manager); the scrim also
closes most overlays. The has-drone? prompt requires a choice.

### File picker

**Browse files…**, **Add images…**, **Test image…** and **Test video…** open an in-app chooser
instead of a native dialog, so it follows the window theme and reflows with it:

- breadcrumb path bar with parent / refresh buttons, plus a **Places** sidebar
  (**Home**, **Dataset images**, **Project**, **Downloads**, **Pictures**,
  **Videos**, **Documents**) on wide windows;
- **Supported** / **Images** / **Videos** / **All files** filter chips and a
  **Hidden files** toggle; the request's extensions decide which chips appear;
- lazy list, folders first, with image thumbnails, file size and modified date.
  A single click selects a file (or toggles it with a check mark when the action
  allows several); a double click opens right away. Folders navigate on click;
- save mode adds a **File name** field with the resolved target path and an
  overwrite warning, which is how **Test image…** picks the image and then the
  prediction destination in two steps.

`Esc`, the close button, or the scrim cancels without changing anything.

### Screenshot harness (development)

The UI is covered by an off-screen renderer that draws every screen (including
the warehouse, editor and file picker) at several window sizes and runs a
fast-log stress check:

```bash
cd app
../.gradle-dist/gradle-8.10.2/bin/gradle test        # label-update logic
../.gradle-dist/gradle-8.10.2/bin/gradle screenshots # images -> app/build/screenshots/*.png
```

---

## 3. Warehouse — datasets & produced weights

Everything the app creates lives under `warehouse/` in the project root:

```
warehouse/
├── datasets/
│   └── <id>/
│       ├── meta.properties      name, description, timestamps
│       ├── images/
│       ├── labels/
│       ├── train.txt
│       └── valid.txt
├── weights/
│   └── <model>/<timestamp>_<dataset>/
│       ├── best.pt / *.weights
│       └── meta.properties      model, dataset, source path, note
├── .trash/                      deleted datasets waiting to be purged
└── state.properties             activeDataset=<id>
```

`warehouse/` is gitignored; it holds only user data.

### First launch: automatic import

The first time the app starts after this change it **moves** the existing
`dataset/images`, `dataset/labels`, `dataset/train.txt` and `dataset/valid.txt`
into `warehouse/datasets/drone-dataset/` and recreates them as symlinks:

```
dataset/images    -> warehouse/datasets/drone-dataset/images
dataset/labels    -> warehouse/datasets/drone-dataset/labels
dataset/train.txt -> warehouse/datasets/drone-dataset/train.txt
dataset/valid.txt -> warehouse/datasets/drone-dataset/valid.txt
```

The files are renamed within the project filesystem, so even a 14 GB dataset
moves instantly (no copy). The symlinks keep every existing script —
`cfg/obj.data`, `cfg/data.yaml`, `scripts/split_train_valid.py` — working with
its hard-coded `dataset/...` paths. If the move is interrupted, a marker
(`warehouse/.migration-in-progress`) lets the next start finish it.

### Dataset CRUD

Open **Warehouse** from the workbench top bar, the **Warehouse** button in the
Dataset card, or with `Ctrl+Shift+D`.

| Action | What it does |
|---|---|
| **New** | create a dataset (name + description) with empty images/labels/splits; it becomes active |
| **Open images** | activate it if needed, then open the image manager |
| **Activate** | mount it at `dataset/` for the next train/test run |
| **Rename** | edit name and description; the folder id stays stable |
| **Delete** | move it to `warehouse/.trash/` and purge it; the active dataset can't be deleted |
| **Refresh** | rescan the library and archived weights |

Exactly one dataset is active at a time. New images, labels, drops and training
all use that dataset. Switching datasets is blocked while a training or test
process runs, so a run can never change datasets mid-flight.

### Produced weights

After every **successful** training run started from the app, the produced
weights are copied to:

```
warehouse/weights/<model>/<yyyyMMdd-HHmmss>_<dataset>/
```

with a `meta.properties` sidecar (model, dataset, creation time, source path,
note). The Warehouse screen lists them with size/date and offers **Open folder**
and **Delete**. Export formats are not archived; they stay next to the source
checkpoint under `runs/<model>/weights/`.

### Tests

```bash
cd app
../.gradle-dist/gradle-8.10.2/bin/gradle test
```

The suite covers warehouse create/rename/activate/delete, first-run import,
interrupted-migration recovery, weight archiving, and the label-update helpers.

---

## 4. Command-line usage (everything)

All commands run from the project root: `cd /home/kintoki/Documents/drone-trainer`.
The CLI still uses `dataset/...`; those paths are symlinks to the **active**
warehouse dataset, so CLI and app always operate on the same data. To work on a
different dataset, create/activate it in **Warehouse** first.

### 4.1 Dataset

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

### 4.2 Train

```bash
# Darknet (yolov3-tiny) — ~2.5 h at 6000 iters; weights -> backup/yolov3-tiny-drone_final.weights
./scripts/train.sh yolov3-tiny
# quick smoke test (tiny budget):
MAX_BATCHES=100 ./scripts/train.sh yolov3-tiny

# Ultralytics (recommended) — model -> runs/<model>/weights/best.pt
.venv-ultralytics/bin/python scripts/train_ultralytics.py yolov11n --epochs 100
.venv-ultralytics/bin/python scripts/train_ultralytics.py yolov11n --epochs 100 --imgsz 640 --batch 16
# any model id from: yolov5n yolov5s yolov8n yolov8s yolov10n yolov11n yolov11s yolov12n yolov12s

# Preflight the selected model, active warehouse dataset, labels, and training dependencies
.venv-ultralytics/bin/python scripts/verify_training.py yolov11n
.venv-ultralytics/bin/python scripts/verify_training.py yolov3-tiny
# add --skip-image-decode for a faster path/label-only scan
```

### 4.3 Test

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

### 4.4 Environment knobs

| Variable | Applies to | Default | Meaning |
|---|---|---|---|
| `MAX_BATCHES` | Darknet train | (cfg value) | override `max_batches` for a quick run |
| `CAM` | Darknet stream | `0` | camera index (`0` = built-in ASUS webcam) |
| `THRESH` | Darknet stream | `0.25` | confidence threshold |
| `VAL_RATIO` | split | `0.2` | validation fraction |
| `SEED` | split | `42` | shuffle seed |

Ultralytics equivalents are CLI flags: `--cam`, `--conf`, `--epochs`, `--imgsz`, `--batch`.

---

## 5. Adopting a new dataset (the pipeline)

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

## 6. Retraining properly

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
`_final.weights`. When started from the app, a successful run also copies those
weights into `warehouse/weights/<model>/<timestamp>_<dataset>/`. So the loop is
simply: **add images → re-train → test**.

---

## 7. Camera selection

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

## 8. Project layout

```
drone-trainer/
├── app/                    Compose Desktop app — Material 3, adaptive layout
│   ├── src/main/kotlin/com/dronetrainer/
│   │   ├── Main.kt          entry point, window sizing, processes, drag-and-drop
│   │   ├── AppState.kt      UI state, status tones, modal stack
│   │   ├── data/            models, dataset access, warehouse storage/migration
│   │   ├── ui/Theme.kt      Material 3 light/dark schemes, typography, shapes
│   │   ├── ui/Adaptive.kt   window size classes and breakpoints
│   │   ├── ui/Components.kt cards, status pills, drop zone, log pane
│   │   ├── ui/WorkbenchScreen.kt
│   │   ├── ui/DatasetScreen.kt
│   │   ├── ui/WarehouseScreen.kt  dataset/weights library and CRUD
│   │   ├── ui/FilePicker.kt   in-app file chooser (places, filters, save mode)
│   │   └── ui/Overlays.kt   has-drone?, box editor, dataset editor, confirmation
│   └── src/test/kotlin/     screenshot harness + warehouse/label unit tests
├── install.sh              one-shot installer/repair (Python env + app bundle)
├── run-app.sh              launch the app from source
├── warehouse/              datasets + archived weights (gitignored)
├── dataset/                active dataset mount (symlinks into warehouse/)
├── cfg/{obj.names,obj.data,data.yaml,yolov3-tiny-drone.cfg}
├── scripts/{bootstrap_dataset,integrate_datasets,adopt_dataset,adopt_mavvid,split_train_valid,train,train_ultralytics,test,test_ultralytics}
├── backup/                 Darknet trained weights
├── runs/                   Ultralytics training runs + predictions
├── .venv-ultralytics/      Python 3.12 venv (CUDA torch + ultralytics)
└── README.md
```

---

## 9. Notes / caveats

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
- **App drag-and-drop** uses an AWT `DropTarget` over the whole window instead of
  Compose's experimental `onExternalDrag`, which is unreliable on Linux/Wayland. The
  drop zone is a visual affordance and also opens the file picker.
- **Warehouse mount:** `dataset/images`, `dataset/labels`, `dataset/train.txt` and
  `dataset/valid.txt` are symlinks to the active warehouse dataset. Don't delete
  `warehouse/` while the app is installed; it holds every dataset and archived weight.
- **UI stack** is Compose Desktop 1.7.3 with Material 3 (`compose.material3`); icons
  are the core Material icon set, and the theme toggle / drone mark are drawn with
  `Canvas` so the app ships no extra icon or image assets.
- **First Ultralytics train/val** downloads the model weights (a few MB) on demand.
