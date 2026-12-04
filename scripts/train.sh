#!/usr/bin/env bash
# Darknet fine-tune entry point.
#
# Usage:
#   ./scripts/train.sh [model]           # default yolov3-tiny
#   MAX_BATCHES=200 ./scripts/train.sh   # smoke-test with a tiny budget
#
# Steps: extract the pretrained backbone (partial weights) once, then run
# `darknet detector train` against cfg/obj.data.
set -euo pipefail

DARKNET_DIR=/home/kintoki/Documents/darknet
DARKNET="$DARKNET_DIR/darknet"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

MODEL="${1:-yolov3-tiny}"
MAX_BATCHES="${MAX_BATCHES:-}"

case "$MODEL" in
  yolov3-tiny)
    BASE_CFG="$DARKNET_DIR/cfg/yolov3-tiny.cfg"
    BASE_WEIGHTS="$DARKNET_DIR/yolov3-tiny.weights"
    DRONE_CFG="$ROOT/cfg/yolov3-tiny-drone.cfg"
    PARTIAL="$ROOT/backup/yolov3-tiny.conv.15"
    CUT=15
    ;;
  *)
    echo "Unknown model: $MODEL (available: yolov3-tiny)" >&2
    exit 1
    ;;
esac

mkdir -p "$ROOT/backup"

# 0) refresh train.txt / valid.txt so newly-added images are included
echo ">> refreshing dataset split ..."
python3 scripts/split_train_valid.py

CFG="$DRONE_CFG"
if [ -n "$MAX_BATCHES" ]; then
  CFG="$ROOT/backup/.smoke-$(basename "$DRONE_CFG")"
  sed "s/^max_batches = .*/max_batches = $MAX_BATCHES/" "$DRONE_CFG" > "$CFG"
  echo ">> smoke-test cfg (max_batches=$MAX_BATCHES) -> $CFG"
fi

# 1) extract pretrained backbone weights once
if [ ! -s "$PARTIAL" ]; then
  echo ">> extracting backbone (first $CUT layers) from $BASE_WEIGHTS ..."
  "$DARKNET" partial "$BASE_CFG" "$BASE_WEIGHTS" "$PARTIAL" "$CUT"
fi

# 2) train
echo ">> training $MODEL (cfg: $(basename "$CFG")) ..."
exec "$DARKNET" detector train cfg/obj.data "$CFG" "$PARTIAL"
