#!/usr/bin/env bash
# Test a retrained Darknet model.
#
# Usage:
#   ./scripts/test.sh <model> <image>       # detect on one image (saves predictions.jpg)
#   ./scripts/test.sh <model> --map         # mAP on the valid set
#   ./scripts/test.sh <model> --stream      # realtime webcam (q to quit); CAM=0 THRESH=0.25
set -euo pipefail

DARKNET_DIR=/home/kintoki/Documents/darknet
DARKNET="$DARKNET_DIR/darknet"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

MODEL="${1:-yolov3-tiny}"
ACTION="${2:-}"
CAM="${CAM:-0}"
THRESH="${THRESH:-0.25}"

case "$MODEL" in
  yolov3-tiny)
    DRONE_CFG="$ROOT/cfg/yolov3-tiny-drone.cfg"
    ;;
  *)
    echo "Unknown model: $MODEL (available: yolov3-tiny)" >&2
    exit 1
    ;;
esac

# ---- locate trained weights (prefer _final, else highest-numbered) ----
PREFIX="$(basename "$DRONE_CFG" .cfg)"
WEIGHTS=""
if [ -f "$ROOT/backup/${PREFIX}_final.weights" ]; then
  WEIGHTS="$ROOT/backup/${PREFIX}_final.weights"
else
  WEIGHTS="$(ls "$ROOT/backup/${PREFIX}"_[0-9]*.weights 2>/dev/null | sort -V | tail -1 || true)"
fi
if [ -z "$WEIGHTS" ]; then
  echo ">> no trained weights found in backup/ — run training first." >&2
  exit 1
fi
echo ">> using weights: $WEIGHTS"

# Resolve + validate the action while still in $ROOT (relative paths ok)
OBJ_DATA="$ROOT/cfg/obj.data"
MODE=""
IMG=""
OUT=""

if [ "${3:-}" = "--out" ] && [ -n "${4:-}" ]; then
  OUT="$(readlink -f "${4}")"
elif [ "${4:-}" = "--out" ] && [ -n "${5:-}" ]; then
  OUT="$(readlink -f "${5}")"
fi

if [ "$ACTION" = "--map" ]; then
  MODE="map"
elif [ "$ACTION" = "--stream" ]; then
  MODE="stream"
elif [ "$ACTION" = "--video" ]; then
  if [ -z "${3:-}" ] || [ ! -f "${3}" ]; then
    echo "Usage: $0 <model> --video VIDEO [--out OUT.mp4]" >&2
    exit 1
  fi
  MODE="video"
  IMG="$(readlink -f "${3}")"
elif [ -n "$ACTION" ] && [ -f "$ACTION" ]; then
  MODE="test"
  IMG="$(readlink -f "$ACTION")"
else
  echo "Usage: $0 <model> <image> [--out OUT] # detect on one image"
  echo "       $0 <model> --map               # mAP on valid set"
  echo "       $0 <model> --stream            # realtime webcam"
  exit 1
fi

# Run darknet from its own directory so load_alphabet() finds data/labels/.
cd "$DARKNET_DIR"
if [ "$MODE" = "map" ]; then
  exec "$DARKNET" detector valid "$OBJ_DATA" "$DRONE_CFG" "$WEIGHTS"
elif [ "$MODE" = "test" ]; then
  "$DARKNET" detector test "$OBJ_DATA" "$DRONE_CFG" "$WEIGHTS" "$IMG" -thresh "$THRESH"
  if [ -f "$DARKNET_DIR/predictions.jpg" ]; then
    OUT_DEST="${OUT:-$ROOT/runs/darknet-predict/predictions.jpg}"
    mkdir -p "$(dirname "$OUT_DEST")"
    cp "$DARKNET_DIR/predictions.jpg" "$OUT_DEST"
    echo ">> annotated image saved to $OUT_DEST"
  fi
elif [ "$MODE" = "video" ]; then
  OUT_DEST="${OUT:-$ROOT/runs/darknet-predict/video.mp4}"
  mkdir -p "$(dirname "$OUT_DEST")"
  cd "$DARKNET_DIR"
  "$DARKNET" detector demo "$OBJ_DATA" "$DRONE_CFG" "$WEIGHTS" "$IMG" -thresh "$THRESH" -out_filename "$OUT_DEST"
  if [ ! -f "$OUT_DEST" ] || [ ! -s "$OUT_DEST" ]; then
    echo ">> Darknet did not produce an annotated video at $OUT_DEST" >&2
    exit 1
  fi
  echo ">> annotated video saved to $OUT_DEST"
else
  # realtime webcam via the OpenCV helper (built by webcam_detect.sh)
  WEBDET="$DARKNET_DIR/webcam_detect"
  if [ ! -x "$WEBDET" ]; then
    echo ">> webcam_detect helper not built. One-time setup:" >&2
    echo "   sudo pacman -S --needed opencv cudnn" >&2
    echo "   cd $DARKNET_DIR && bash webcam_detect.sh" >&2
    echo ">> (then re-run this command)" >&2
    exit 1
  fi
  exec "$WEBDET" "$OBJ_DATA" "$DRONE_CFG" "$WEIGHTS" "$CAM" "$THRESH"
fi
