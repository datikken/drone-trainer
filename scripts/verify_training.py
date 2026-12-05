#!/usr/bin/env python3
"""Preflight the trainer's selected model and active dataset.

Usage:
  .venv-ultralytics/bin/python scripts/verify_training.py yolov11n
  .venv-ultralytics/bin/python scripts/verify_training.py yolov3-tiny

The selected model must be supplied explicitly because the UI's current model
selection is not persisted for command-line tools to read. Ultralytics may
download its selected pretrained checkpoint if it is not already available.
"""
import argparse
import hashlib
import importlib
import math
import os
import random
import re
import subprocess
import sys
import tempfile
from pathlib import Path

from train_ultralytics import MODELS as ULTRALYTICS_CHECKPOINTS


ROOT = Path(__file__).resolve().parent.parent
IMAGE_EXTENSIONS = {".jpg", ".jpeg", ".png", ".bmp"}
ULTRALYTICS_MODELS = {
    "yolov8n",
    "yolov8s",
    "yolov11n",
    "yolov11s",
    "yolov12n",
}
APP_MODELS = {"yolov3-tiny", *ULTRALYTICS_MODELS}
DARKNET_DIR = Path("/home/kintoki/Documents/darknet")


class Report:
    def __init__(self):
        self.errors = 0
        self.warnings = 0

    def pass_(self, title, detail):
        print(f"[PASS] {title}: {detail}")

    def warn(self, title, detail):
        self.warnings += 1
        print(f"[WARN] {title}: {detail}")

    def fail(self, title, detail):
        self.errors += 1
        print(f"[FAIL] {title}: {detail}")


def resolved_path(value, base):
    path = Path(os.path.expandvars(str(value))).expanduser()
    if not path.is_absolute():
        path = base / path
    return path.resolve()


def load_data_yaml(config_file, report):
    try:
        yaml_parser = importlib.import_module("ultralytics.utils").YAML
        config = yaml_parser.load(config_file)
    except (ImportError, AttributeError) as error:
        report.fail("Ultralytics YAML parser", f"cannot import the trainer's parser: {error}")
        return None
    except (OSError, UnicodeError, TypeError, ValueError, SyntaxError) as error:
        report.fail("Dataset YAML", f"cannot parse {config_file}: {error}")
        return None
    if not isinstance(config, dict):
        report.fail("Dataset YAML", "top-level YAML value must be a mapping")
        return None
    report.pass_("Dataset YAML", f"parsed {config_file}")
    return config


def planned_training_split(report):
    image_dir = ROOT / "dataset" / "images"
    if not image_dir.is_dir():
        report.fail("Training images", f"split script input is missing: {image_dir}")
        return [], []
    try:
        image_names = sorted(
            name
            for name in os.listdir(image_dir)
            if Path(name).suffix.lower() in IMAGE_EXTENSIONS
            and (image_dir / name).is_file()
        )
        val_ratio = float(os.environ.get("VAL_RATIO", "0.2"))
        seed = int(os.environ.get("SEED", "42"))
    except (OSError, ValueError) as error:
        report.fail("Training split", f"cannot read split inputs/settings: {error}")
        return [], []
    if not 0 < val_ratio < 1:
        report.fail("Training split", f"VAL_RATIO must be between 0 and 1, got {val_ratio}")
        return [], []
    if len(image_names) < 2:
        report.fail("Training split", f"at least two images are required, found {len(image_names)}")
        return [], []

    random.Random(seed).shuffle(image_names)
    val_count = max(1, int(len(image_names) * val_ratio))
    train_names, val_names = image_names[val_count:], image_names[:val_count]
    if not train_names:
        report.fail("Training split", "split settings would leave no training images")
        return [], []
    train_images = [(image_dir / name).resolve() for name in train_names]
    val_images = [(image_dir / name).resolve() for name in val_names]
    report.pass_(
        "Training split preview",
        f"{len(train_images)} train / {len(val_images)} validation images (seed={seed}, VAL_RATIO={val_ratio})",
    )
    return train_images, val_images


def label_path_for(image, data_root):
    parts = list(image.parts)
    for index in range(len(parts) - 1, -1, -1):
        if parts[index] == "images":
            parts[index] = "labels"
            return Path(*parts).with_suffix(".txt")
    try:
        relative = image.relative_to(data_root)
    except ValueError:
        relative = Path(image.name)
    return (data_root / "labels" / relative).with_suffix(".txt")


def verify_labels(images, data_root, class_names, report, split_name):
    class_counts = [0] * len(class_names)
    missing_labels = 0
    malformed = 0
    boundary_warnings = 0
    degenerate_boxes = 0
    for image in images:
        label = label_path_for(image, data_root)
        if not label.is_file():
            missing_labels += 1
            continue
        try:
            rows = label.read_text(encoding="utf-8").splitlines()
        except (OSError, UnicodeError) as error:
            malformed += 1
            if malformed <= 10:
                report.fail(f"{split_name} label", f"cannot read {label}: {error}")
            continue
        for line_number, row in enumerate(rows, start=1):
            fields = row.split()
            if not fields:
                continue
            try:
                if len(fields) != 5:
                    raise ValueError("expected class_id x_center y_center width height")
                row = [float(value) for value in fields]
                if not all(math.isfinite(value) for value in row):
                    raise ValueError("class and coordinates must be finite numbers")
                class_value, x, y, width, height = row
                if not class_value.is_integer():
                    raise ValueError("class id must be an integer")
                class_id = int(class_value)
                if class_id < 0 or class_id >= len(class_names):
                    raise ValueError(f"class id {class_id} is outside 0..{len(class_names) - 1}")
                if not (
                    -0.01 <= x <= 1.01
                    and -0.01 <= y <= 1.01
                    and 0 <= width <= 1.01
                    and 0 <= height <= 1.01
                ):
                    raise ValueError("coordinates exceed Ultralytics' normalized-label tolerance")
                if width == 0 or height == 0:
                    degenerate_boxes += 1
                    continue
                if x < 0 or x > 1 or y < 0 or y > 1 or width > 1 or height > 1:
                    boundary_warnings += 1
                class_counts[class_id] += 1
            except ValueError as error:
                malformed += 1
                if malformed <= 10:
                    report.fail(f"{split_name} label", f"{label}:{line_number}: {error}")
    if missing_labels:
        report.warn(
            f"{split_name} labels",
            f"{missing_labels} images have no label file; the training splitter treats these as background",
        )
    if malformed == 0:
        report.pass_(f"{split_name} labels", "all present labels use valid YOLO detection rows")
    elif malformed > 10:
        report.fail(f"{split_name} labels", f"{malformed} malformed rows/files total")
    if boundary_warnings:
        report.warn(
            f"{split_name} label bounds",
            f"{boundary_warnings} row(s) use edge coordinates within Ultralytics' 1% tolerance",
        )
    if degenerate_boxes:
        report.warn(
            f"{split_name} label boxes",
            f"{degenerate_boxes} zero-area box(es) are accepted by the loader but provide no useful object target",
        )
    for index, class_name in enumerate(class_names):
        if class_counts[index] == 0:
            report.warn(f"{split_name} class coverage", f"no labeled objects for class {index} ({class_name})")
    return class_counts


def check_active_warehouse(train_path, val_path, image_root, report):
    state_file = ROOT / "warehouse" / "state.properties"
    if not state_file.is_file():
        report.warn("Active warehouse", "state.properties not found; dataset mount cannot be cross-checked")
        return
    state = {}
    try:
        for line in state_file.read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.lstrip().startswith("#"):
                key, value = line.split("=", 1)
                state[key.strip()] = value.strip()
    except (OSError, UnicodeError) as error:
        report.fail("Active warehouse", f"cannot read state: {error}")
        return
    dataset_id = state.get("activeDataset")
    if not dataset_id:
        report.fail("Active warehouse", "activeDataset is not set")
        return
    active_dir = (ROOT / "warehouse" / "datasets" / dataset_id).resolve()
    if not active_dir.is_dir():
        report.fail("Active warehouse", f"dataset directory is missing: {active_dir}")
        return
    expected_images = (active_dir / "images").resolve()
    if image_root.resolve() != expected_images:
        report.fail(
            "Active dataset images",
            f"training uses {image_root.resolve()}, warehouse has {expected_images}",
        )
    else:
        report.pass_("Active dataset images", f"{dataset_id} -> {expected_images}")
    for actual, expected, label in (
        (train_path, (active_dir / "train.txt").resolve(), "train split"),
        (val_path, (active_dir / "valid.txt").resolve(), "validation split"),
    ):
        if actual.resolve() != expected:
            report.fail(label, f"configured path resolves to {actual.resolve()}, expected {expected}")
        else:
            report.pass_(label, f"resolves to active warehouse split")


def check_dataset_splits(train_images, val_images, data_root, class_names, report, decode_images):
    overlap = set(train_images) & set(val_images)
    if overlap:
        report.fail("Train/validation separation", f"{len(overlap)} image(s) appear in both splits")
    else:
        report.pass_("Train/validation separation", "no identical image paths shared")

    train_counts = verify_labels(train_images, data_root, class_names, report, "train")
    val_counts = verify_labels(val_images, data_root, class_names, report, "validation")

    if decode_images:
        try:
            image_module = importlib.import_module("PIL.Image")
        except ImportError as error:
            report.fail("Image decoding", f"Pillow is unavailable: {error}")
        else:
            corrupt = 0
            for image_path in sorted(set(train_images + val_images)):
                try:
                    with image_module.open(image_path) as image:
                        image.verify()
                except (OSError, ValueError) as error:
                    corrupt += 1
                    if corrupt <= 10:
                        report.fail("Image decoding", f"{image_path}: {error}")
            if corrupt == 0:
                report.pass_("Image decoding", f"all {len(set(train_images + val_images))} images verified")
            elif corrupt > 10:
                report.fail("Image decoding", f"{corrupt} corrupt images total")
    return train_counts, val_counts


def check_ultralytics_data(report, decode_images):
    config_file = ROOT / "cfg" / "data.yaml"
    if not config_file.is_file():
        report.fail("Dataset config", f"missing {config_file}")
        return None
    config = load_data_yaml(config_file, report)
    if config is None:
        return None

    try:
        check_det_dataset = importlib.import_module("ultralytics.data.utils").check_det_dataset
        check_det_dataset(config_file, autodownload=False)
    except (ImportError, AttributeError, OSError, TypeError, ValueError, SyntaxError) as error:
        report.fail("Ultralytics dataset loader", str(error))
    else:
        report.pass_("Ultralytics dataset loader", "accepted the configured dataset without downloading")

    raw_class_count = config.get("nc")
    try:
        class_count = int(raw_class_count)
        if isinstance(raw_class_count, bool) or class_count <= 0:
            raise ValueError
    except (TypeError, ValueError):
        report.fail("Dataset classes", f"nc must be a positive integer, got {raw_class_count!r}")
        class_count = 0

    raw_names = config.get("names")
    if isinstance(raw_names, dict):
        try:
            names = [raw_names[key] for key in sorted(raw_names, key=lambda key: int(key))]
        except (ValueError, TypeError):
            names = []
    elif isinstance(raw_names, (list, tuple)):
        names = list(raw_names)
    elif isinstance(raw_names, str):
        names = [raw_names]
    else:
        names = []
    if not names or any(not isinstance(name, str) or not name.strip() for name in names):
        report.fail("Dataset classes", "names must contain at least one non-empty class name")
    elif class_count != len(names):
        report.fail("Dataset classes", f"nc={class_count} but names contains {len(names)} item(s)")
    elif len({name.strip().casefold() for name in names}) != len(names):
        report.fail("Dataset classes", "class names must be unique")
    else:
        report.pass_("Dataset classes", f"{class_count}: {', '.join(names)}")

    if not isinstance(config.get("path"), (str, Path)):
        report.fail("Dataset root", "path must be set to a directory")
        data_root = config_file.parent.resolve()
    else:
        data_root = resolved_path(config["path"], config_file.parent)
        if data_root.is_dir():
            report.pass_("Dataset root", str(data_root))
        else:
            report.fail("Dataset root", f"directory does not exist: {data_root}")

    train_setting = config.get("train")
    val_setting = config.get("val")
    if train_setting is None or val_setting is None:
        report.fail("Dataset splits", "both train and val must be configured")
        return None

    train_path = resolved_path(train_setting, data_root) if isinstance(train_setting, (str, Path)) else None
    val_path = resolved_path(val_setting, data_root) if isinstance(val_setting, (str, Path)) else None
    if train_path is None or not train_path.is_file():
        report.fail("Train setting", f"expected a split-list file, got {train_setting!r}")
    else:
        report.pass_("Train setting", str(train_path))
        if not os.access(train_path, os.W_OK):
            report.fail("Train setting", f"split list is not writable: {train_path}")
    if val_path is None or not val_path.is_file():
        report.fail("Validation setting", f"expected a split-list file, got {val_setting!r}")
    else:
        report.pass_("Validation setting", str(val_path))
        if not os.access(val_path, os.W_OK):
            report.fail("Validation setting", f"split list is not writable: {val_path}")

    training_image_root = (ROOT / "dataset" / "images").resolve()
    configured_image_root = (data_root / "images").resolve()
    if configured_image_root != training_image_root:
        report.fail(
            "Training image root",
            f"data.yaml resolves to {configured_image_root}, but the split script reads {training_image_root}",
        )
    else:
        report.pass_("Training image root", str(configured_image_root))
    labels_dir = (ROOT / "dataset" / "labels").resolve()
    if not labels_dir.is_dir() or not os.access(labels_dir, os.W_OK):
        report.fail("Training labels", f"split script needs a writable labels directory: {labels_dir}")
    else:
        report.pass_("Training labels", f"writable directory {labels_dir}")

    if train_path is not None and val_path is not None and train_path.is_file() and val_path.is_file():
        check_active_warehouse(train_path, val_path, training_image_root, report)
        class_names = [name.strip() for name in names if isinstance(name, str) and name.strip()]
        train_images, val_images = planned_training_split(report)
        check_dataset_splits(
            train_images,
            val_images,
            data_root,
            class_names,
            report,
            decode_images=decode_images,
        )
    return config


def check_ultralytics_model(model_id, report, image_size):
    expected_python = ROOT / ".venv-ultralytics" / "bin" / "python"
    if os.path.abspath(sys.executable) != os.path.abspath(expected_python):
        report.fail("Python interpreter", f"run with {expected_python}; current interpreter is {sys.executable}")
    else:
        report.pass_("Python interpreter", sys.executable)
    if sys.version_info[:2] == (3, 12):
        report.pass_("Python version", sys.version.split()[0])
    else:
        report.fail("Python version", f"install.sh provisions Python 3.12; found {sys.version.split()[0]}")

    try:
        torch = importlib.import_module("torch")
        report.pass_("PyTorch", torch.__version__)
    except ImportError as error:
        report.fail("PyTorch", f"cannot import: {error}")
        torch = None

    for label, module_name in (
        ("Torchvision", "torchvision"),
        ("OpenCV", "cv2"),
        ("NumPy", "numpy"),
        ("Pillow", "PIL"),
    ):
        try:
            importlib.import_module(module_name)
        except ImportError as error:
            report.fail(label, f"cannot import: {error}")
        else:
            report.pass_(label, "imported")

    try:
        ultralytics = importlib.import_module("ultralytics")
        report.pass_("Ultralytics", ultralytics.__version__)
        YOLO = ultralytics.YOLO
    except (ImportError, AttributeError) as error:
        report.fail("Ultralytics", f"cannot import YOLO: {error}")
        YOLO = None

    if torch is not None:
        if torch.cuda.is_available():
            try:
                device_name = torch.cuda.get_device_name(0)
                free_bytes, total_bytes = torch.cuda.mem_get_info(0)
                report.pass_(
                    "Training device",
                    f"CUDA device 0: {device_name}; {free_bytes / 2**30:.1f} GiB free / {total_bytes / 2**30:.1f} GiB",
                )
            except RuntimeError as error:
                report.fail("Training device", f"CUDA is reported available but device 0 failed: {error}")
        else:
            report.fail("Training device", "train_ultralytics.py defaults to device 0, but CUDA is unavailable")
        report.pass_("Training parameters", "epochs=100, imgsz=640, batch=16, device=0 (app defaults)")

    if YOLO is None or torch is None:
        return
    checkpoint_name = ULTRALYTICS_CHECKPOINTS[model_id]
    local_checkpoint = ROOT / checkpoint_name
    checkpoint = str(local_checkpoint) if local_checkpoint.is_file() else checkpoint_name
    if local_checkpoint.is_file():
        report.pass_("Pretrained checkpoint", f"using local file {local_checkpoint}")
    else:
        report.warn("Pretrained checkpoint", f"{checkpoint_name} is not in the project; Ultralytics will resolve/download it")
    try:
        detector = YOLO(checkpoint)
        if detector.task != "detect":
            report.fail("Selected model", f"expected detection task, got {detector.task!r}")
            return
        raw_model = detector.model
        if raw_model is None:
            report.fail("Selected model", "YOLO loaded without a model")
            return
        parameter_count = sum(parameter.numel() for parameter in raw_model.parameters())
        raw_model.eval().to("cpu")
        with torch.inference_mode():
            raw_model(torch.zeros(1, 3, image_size, image_size))
        report.pass_(
            "Selected model",
            f"{model_id} loaded and completed a {image_size}x{image_size} CPU forward pass ({parameter_count:,} parameters)",
        )
    except Exception as error:
        report.fail("Selected model", f"{model_id} could not load/run from {checkpoint}: {type(error).__name__}: {error}")


def read_key_values(file, separator):
    values = {}
    for line in file.read_text(encoding="utf-8").splitlines():
        stripped = line.strip()
        if not stripped or stripped.startswith(("#", ";")) or separator not in line:
            continue
        key, value = line.split(separator, 1)
        values[key.strip()] = value.strip()
    return values


def check_darknet_model(report, decode_images):
    script = ROOT / "scripts" / "train.sh"
    data_file = ROOT / "cfg" / "obj.data"
    names_file = ROOT / "cfg" / "obj.names"
    custom_cfg = ROOT / "cfg" / "yolov3-tiny-drone.cfg"
    base_cfg = DARKNET_DIR / "cfg" / "yolov3-tiny.cfg"
    base_weights = DARKNET_DIR / "yolov3-tiny.weights"
    binary = DARKNET_DIR / "darknet"

    for title, path, executable in (
        ("Darknet training script", script, False),
        ("Darknet custom config", custom_cfg, False),
        ("Darknet base config", base_cfg, False),
        ("Darknet pretrained weights", base_weights, False),
        ("Darknet binary", binary, True),
    ):
        if path.is_file() and (not executable or os.access(path, os.X_OK)):
            report.pass_(title, str(path))
        else:
            report.fail(title, f"missing or unusable: {path}")
    if not all(path.is_file() for path in (data_file, names_file, custom_cfg, base_cfg, base_weights, binary)):
        return

    try:
        data = read_key_values(data_file, "=")
        class_count = int(data["classes"])
        names = [line.strip() for line in names_file.read_text(encoding="utf-8").splitlines() if line.strip()]
        cfg_text = custom_cfg.read_text(encoding="utf-8")
    except (OSError, UnicodeError, KeyError, ValueError) as error:
        report.fail("Darknet configuration", str(error))
        return
    if class_count != len(names):
        report.fail("Darknet classes", f"obj.data has {class_count}, obj.names has {len(names)}")
    else:
        report.pass_("Darknet classes", f"{class_count}: {', '.join(names)}")

    yolo_sections = []
    section = None
    latest_filters = None
    current_yolo_classes = None
    current_yolo_filters = None
    current_yolo_num = 3
    current_yolo_mask_count = None
    for line in cfg_text.splitlines():
        header = re.match(r"^\s*\[([^\]]+)\]\s*$", line)
        if header:
            if section == "yolo":
                yolo_sections.append(
                    (current_yolo_classes, current_yolo_filters, current_yolo_num, current_yolo_mask_count)
                )
            section = header.group(1).strip().lower()
            if section == "yolo":
                current_yolo_classes = None
                current_yolo_filters = latest_filters
                current_yolo_num = 3
                current_yolo_mask_count = None
            continue
        if "=" not in line:
            continue
        key, value = (part.strip() for part in line.split("=", 1))
        if section == "convolutional" and key == "filters":
            try:
                latest_filters = int(value)
            except ValueError:
                pass
        elif section == "yolo":
            if key == "classes":
                try:
                    current_yolo_classes = int(value)
                except ValueError:
                    pass
            elif key == "num":
                try:
                    current_yolo_num = int(value)
                except ValueError:
                    pass
            elif key == "mask":
                current_yolo_mask_count = len(value.split(","))
    if section == "yolo":
        yolo_sections.append(
            (current_yolo_classes, current_yolo_filters, current_yolo_num, current_yolo_mask_count)
        )
    head_errors = report.errors
    if not yolo_sections:
        report.fail("Darknet model heads", "no [yolo] sections found")
    else:
        for index, (head_classes, filters, num_anchors, mask_count) in enumerate(yolo_sections, start=1):
            if head_classes != class_count:
                report.fail("Darknet model heads", f"head {index} classes={head_classes}, obj.data classes={class_count}")
            expected_filters = (class_count + 5) * (mask_count or num_anchors)
            if filters != expected_filters:
                report.fail("Darknet model heads", f"head {index} filters={filters}, expected {expected_filters}")
        if report.errors == head_errors:
            report.pass_("Darknet model heads", f"{len(yolo_sections)} heads match {class_count} class(es)")

    for key in ("train", "valid", "names"):
        if key not in data:
            report.fail("Darknet data paths", f"missing {key}= in {data_file}")
    if any(key not in data for key in ("train", "valid", "names")):
        return
    train_path = resolved_path(data["train"], ROOT)
    val_path = resolved_path(data["valid"], ROOT)
    if not train_path.is_file():
        report.fail("Darknet train setting", f"missing {train_path}")
    if not val_path.is_file():
        report.fail("Darknet validation setting", f"missing {val_path}")
    names_path = resolved_path(data["names"], ROOT)
    if names_path.resolve() != names_file.resolve():
        report.fail("Darknet names setting", f"resolves to {names_path}, expected {names_file}")
    image_root = (ROOT / "dataset" / "images").resolve()
    check_active_warehouse(train_path, val_path, image_root, report)
    if train_path.is_file() and val_path.is_file():
        labels_dir = (ROOT / "dataset" / "labels").resolve()
        if not labels_dir.is_dir() or not os.access(labels_dir, os.W_OK):
            report.fail("Darknet labels", f"split script needs a writable labels directory: {labels_dir}")
        else:
            report.pass_("Darknet labels", f"writable directory {labels_dir}")
        train_images, val_images = planned_training_split(report)
        check_dataset_splits(
            train_images,
            val_images,
            image_root.parent,
            names,
            report,
            decode_images=decode_images,
        )

    with tempfile.TemporaryDirectory(prefix="drone-trainer-darknet-check-") as temp_dir:
        generated_partial = Path(temp_dir) / "yolov3-tiny.conv.15"
        command = [
            str(binary),
            "partial",
            str(base_cfg),
            str(base_weights),
            str(generated_partial),
            "15",
        ]
        try:
            result = subprocess.run(
                command,
                cwd=DARKNET_DIR,
                text=True,
                capture_output=True,
                timeout=120,
                check=False,
            )
        except (OSError, subprocess.TimeoutExpired) as error:
            report.fail("Darknet checkpoint load", str(error))
            return
        if result.returncode != 0 or not generated_partial.is_file() or generated_partial.stat().st_size == 0:
            detail = (result.stderr or result.stdout).strip().splitlines()[-8:]
            report.fail("Darknet checkpoint load", "\n".join(detail) or f"exit code {result.returncode}")
            return
        report.pass_("Darknet checkpoint load", "base config/weights loaded and partial checkpoint generated")
        existing_partial = ROOT / "backup" / "yolov3-tiny.conv.15"
        if existing_partial.is_file():
            if hashlib.sha256(existing_partial.read_bytes()).digest() == hashlib.sha256(generated_partial.read_bytes()).digest():
                report.pass_("Cached Darknet partial weights", f"{existing_partial} matches the current base weights")
            else:
                report.fail(
                    "Cached Darknet partial weights",
                    f"{existing_partial} differs from a fresh extraction; training would load the stale file",
                )


def main():
    parser = argparse.ArgumentParser(description="Verify training paths, labels, dependencies, and model loading.")
    parser.add_argument("model", choices=sorted(APP_MODELS), help="model ID selected in the workbench")
    parser.add_argument(
        "--skip-image-decode",
        action="store_true",
        help="skip opening every image file (paths and labels are still checked)",
    )
    args = parser.parse_args()
    report = Report()
    print(f"Training preflight for {args.model} (project: {ROOT})")

    if args.model in ULTRALYTICS_MODELS:
        check_ultralytics_data(report, decode_images=not args.skip_image_decode)
        check_ultralytics_model(args.model, report, image_size=640)
    else:
        check_darknet_model(report, decode_images=not args.skip_image_decode)

    if report.errors:
        print(f"\nNOT READY: {report.errors} failure(s), {report.warnings} warning(s).")
        return 1
    if report.warnings:
        print(f"\nPREFLIGHT PASSED WITH WARNINGS: {report.warnings}. Training can still fail for runtime reasons.")
    else:
        print("\nPREFLIGHT PASSED. This validates inputs and model loading, not a full training run.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
