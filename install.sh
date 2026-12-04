#!/usr/bin/env bash
#
# Drone Trainer installer / repair script.
#
# On a fresh machine (or after the virtualenv/launcher went missing) this:
#   1. creates .venv-ultralytics with Python 3.12 and CUDA PyTorch,
#   2. installs Ultralytics + OpenCV + ONNX, verifies CUDA and video decoding,
#   3. pre-downloads the base YOLO checkpoints the app offers,
#   4. downloads a JDK 21 + Gradle into .gradle-dist (only if missing),
#   5. builds the Compose bundle and (re)installs the desktop launcher.
#
# Usage:
#   ./install.sh                 # everything
#   ./install.sh --skip-app      # Python environment only
#   ./install.sh --skip-python   # rebuild/reinstall the app only
#   ./install.sh --cpu           # CPU PyTorch (no NVIDIA GPU)
#   ./install.sh --no-launcher   # build the bundle but keep the old launcher
#   ./install.sh --force         # recreate the venv from scratch
#
# Environment overrides:
#   TORCH_INDEX_URL   PyTorch wheel index (default: CUDA 12.8 for Blackwell)
#
set -Eeuo pipefail
[[ "${BASH_VERSINFO[0]:-0}" -ge 4 ]] || {
    echo "run this installer with bash: ./install.sh" >&2
    exit 1
}

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

VENV="$ROOT/.venv-ultralytics"
PY="$VENV/bin/python"
GRADLE_DIST="$ROOT/.gradle-dist"
LOG="$ROOT/install.log"
BUNDLE="$ROOT/app/build/compose/binaries/main/app/drone-trainer"
DESKTOP="$HOME/.local/share/applications/drone-trainer.desktop"
INSTALL_DIR="$HOME/.local/share/drone-trainer"
LAUNCHER_INSTALLED=0

DO_PYTHON=1
DO_APP=1
DO_LAUNCHER=1
SKIP_WEIGHTS=0
FORCE=0
FORCE_TORCH=0
TORCH_INDEX="${TORCH_INDEX_URL:-https://download.pytorch.org/whl/cu128}"

# CUDA wheels are hundreds of MB each; the default 30 s HTTP timeout is too
# tight on slower connections, and 4 parallel downloads is plenty.
export UV_HTTP_TIMEOUT="${UV_HTTP_TIMEOUT:-900}"
export UV_CONCURRENT_DOWNLOADS="${UV_CONCURRENT_DOWNLOADS:-4}"

WARNINGS=()

usage() {
    cat <<'EOF'
Drone Trainer installer / repair script.

Usage:
  ./install.sh                 everything (Python env + app build + launcher)
  ./install.sh --skip-app      Python environment only
  ./install.sh --skip-python   rebuild/reinstall the app only
  ./install.sh --cpu           CPU PyTorch (no NVIDIA GPU)
  ./install.sh --no-launcher   build the bundle but keep the old launcher
  ./install.sh --skip-weights  do not pre-download YOLO checkpoints
  ./install.sh --force         recreate the venv and reinstall PyTorch
  ./install.sh --reinstall-torch  reinstall PyTorch (fix a broken CUDA build)

Environment overrides:
  TORCH_INDEX_URL   PyTorch wheel index (default: CUDA 12.8 for Blackwell)
EOF
    exit 0
}

log() { printf '\n\033[1m==> %s\033[0m\n' "$*"; }
ok() { printf '  \033[32mok\033[0m    %s\n' "$*"; }
skip() { printf '  \033[2mskip\033[0m  %s\n' "$*"; }
warn() {
    printf '  \033[33mwarn\033[0m  %s\n' "$*" >&2
    WARNINGS+=("$*")
}
die() {
    printf '\n\033[31merror\033[0m  %s\n' "$*" >&2
    exit 1
}

for arg in "$@"; do
    case "$arg" in
        --skip-python) DO_PYTHON=0 ;;
        --skip-app) DO_APP=0 ;;
        --no-launcher) DO_LAUNCHER=0 ;;
        --skip-weights) SKIP_WEIGHTS=1 ;;
        --cpu) TORCH_INDEX="https://download.pytorch.org/whl/cpu" ;;
        --force) FORCE=1; FORCE_TORCH=1 ;;
        --reinstall-torch) FORCE_TORCH=1 ;;
        -h | --help) usage ;;
        *) die "unknown option: $arg (try --help)" ;;
    esac
done

(( DO_PYTHON || DO_APP )) || die "nothing to do: both --skip-python and --skip-app given"

mkdir -p "$ROOT"
touch "$LOG"
# Keep a copy of everything this script prints, next to the project.
exec > >(tee -a "$LOG") 2>&1

trap 'printf "\n\033[31minstall failed\033[0m at line %s. See %s\n" "$LINENO" "$LOG" >&2' ERR

# ---------------------------------------------------------------------------
# Preflight
# ---------------------------------------------------------------------------

preflight() {
    log "preflight"
    [[ "$(uname -s)" == "Linux" ]] || die "this installer targets Linux"
    [[ "$(uname -m)" == "x86_64" ]] || warn "only x86_64 is tested (found $(uname -m))"

    for tool in curl tar unzip; do
        command -v "$tool" >/dev/null || die "required tool missing: $tool"
    done
    ok "curl, tar, unzip"

    if ! curl -fsSI --max-time 25 https://pypi.org/simple/ >/dev/null 2>&1; then
        die "no network access to pypi.org — connect to the internet and re-run"
    fi
    ok "network reachable"

    local avail_gb
    avail_gb=$(df -Pk "$ROOT" | awk 'NR==2 { printf "%d", $4 / 1024 / 1024 }')
    if (( avail_gb < 10 )); then
        warn "only ${avail_gb} GB free — PyTorch + CUDA needs ~8 GB, the app ~1 GB"
    else
        ok "${avail_gb} GB free on the project filesystem"
    fi
}

# ---------------------------------------------------------------------------
# Python environment
# ---------------------------------------------------------------------------

UV=""

ensure_uv() {
    if command -v uv >/dev/null 2>&1; then
        UV="$(command -v uv)"
    elif [[ -x "$HOME/.local/bin/uv" ]]; then
        UV="$HOME/.local/bin/uv"
    else
        log "installing uv (Python manager; user-local, no sudo)"
        curl -LsSf https://astral.sh/uv/install.sh | sh
        UV="$HOME/.local/bin/uv"
        [[ -x "$UV" ]] || die "uv installation failed"
        export PATH="$(dirname "$UV"):$PATH"
    fi
    ok "uv $("$UV" --version | awk '{print $2}')"
}

prepare_venv() {
    log "Python environment"
    if [[ -x "$PY" ]] && (( FORCE == 0 )); then
        if "$PY" -c 'import sys; sys.exit(0 if sys.version_info[:2] == (3, 12) else 1)' 2>/dev/null; then
            ok "existing $VENV (Python 3.12)"
            return
        fi
        warn "existing venv uses an unsupported Python — recreating it"
    fi

    # Never recursively delete a path that is not the expected project venv.
    [[ "$VENV" == "$ROOT/.venv-ultralytics" ]] || die "refusing to remove unexpected path: $VENV"
    rm -rf "$VENV"

    "$UV" python install 3.12
    "$UV" venv --python 3.12 "$VENV"
    [[ -x "$PY" ]] || die "venv creation failed"
    ok "created $VENV with Python 3.12"
}

install_python_packages() {
    log "PyTorch + Ultralytics"

    local torch_ok=0
    if (( FORCE_TORCH == 0 )) && "$PY" -c 'import torch, torchvision' >/dev/null 2>&1; then
        torch_ok=1
        ok "PyTorch already installed: $("$PY" -c 'import torch; print(torch.__version__)')"
    fi

    if (( torch_ok == 0 )); then
        printf '  downloading PyTorch from %s\n' "$TORCH_INDEX"
        local reinstall=()
        if (( FORCE_TORCH )); then
            reinstall=(--reinstall)
        fi
        "$UV" pip install "${reinstall[@]}" --python "$PY" --index-url "$TORCH_INDEX" torch torchvision \
            || die "PyTorch install failed (set TORCH_INDEX_URL to another wheel index and retry)"
        ok "PyTorch installed"
    fi

    printf '  installing Ultralytics, OpenCV, ONNX tooling...\n'
    # Constrain torch/torchvision to the CUDA build just installed so the
    # Ultralytics dependency resolver cannot swap in a different wheel.
    local constraints
    constraints="$(mktemp)"
    "$PY" - <<'PY' >"$constraints"
import torch, torchvision
print(f"torch=={torch.__version__.split('+')[0]}")
print(f"torchvision=={torchvision.__version__.split('+')[0]}")
PY
    "$UV" pip install --python "$PY" -c "$constraints" \
        "ultralytics>=8.3,<9" \
        "opencv-python>=4.10,<5" \
        "onnx>=1.16" \
        onnxslim \
        onnxruntime \
        || die "Ultralytics install failed"
    rm -f "$constraints"

    "$PY" -c 'import ultralytics, cv2' || die "Python packages do not import"
    ok "ultralytics + opencv import"
}

verify_python() {
    log "Python verification"
    "$PY" - <<'PY'
import platform
import torch, torchvision, cv2, ultralytics

print(f"  python       {platform.python_version()}")
print(f"  torch        {torch.__version__} (built for CUDA {torch.version.cuda or 'CPU'})")
print(f"  torchvision  {torchvision.__version__}")
print(f"  ultralytics  {ultralytics.__version__}")
print(f"  opencv       {cv2.__version__}")
if torch.cuda.is_available():
    name = torch.cuda.get_device_name(0)
    cap = ".".join(str(part) for part in torch.cuda.get_device_capability(0))
    print(f"  CUDA         available — {name} (sm_{cap.replace('.', '')}, {torch.cuda.get_device_properties(0).total_memory // 2**30} GiB)")
else:
    print("  CUDA         NOT available")
PY

    if ! "$PY" -c 'import torch, sys; sys.exit(0 if torch.cuda.is_available() else 1)'; then
        if command -v nvidia-smi >/dev/null 2>&1; then
            warn "PyTorch cannot reach the GPU (nvidia-smi works). Training/testing will be slow on CPU."
            warn "check the NVIDIA driver, or re-run with --reinstall-torch / a different TORCH_INDEX_URL"
        else
            warn "no NVIDIA GPU detected — the CPU build will be used"
        fi
    fi
}

check_video_io() {
    log "OpenCV video decoding"
    local sample=""
    for candidate in "$ROOT/video2.mp4" "$ROOT/video.mp4"; do
        if [[ -f "$candidate" ]]; then
            sample="$candidate"
            break
        fi
    done
    if [[ -z "$sample" ]]; then
        skip "no sample video in the project to test with"
        return
    fi
    if "$PY" - "$sample" <<'PY'
import sys
import cv2

cap = cv2.VideoCapture(sys.argv[1])
ok, frame = cap.read()
cap.release()
if not ok or frame is None:
    sys.exit(1)
print(f"  ok    decoded a {frame.shape[1]}x{frame.shape[0]} frame from {sys.argv[1].rsplit('/', 1)[-1]}")
PY
    then
        :
    else
        warn "OpenCV could not decode $sample — dropped videos may not extract frames"
    fi
}

qt_missing_libs() {
    local plugin
    plugin=$("$PY" - <<'PY' 2>/dev/null || true
import os
import cv2
candidates = [
    os.path.join(os.path.dirname(cv2.__file__), "qt", "plugins", "platforms", "libqxcb.so"),
    os.path.join(os.path.dirname(cv2.__file__), "qt", "libs", "libqxcb.so"),
]
for path in candidates:
    if os.path.exists(path):
        print(path)
        break
PY
    )
    [[ -n "$plugin" ]] || return 0
    ldd "$plugin" 2>/dev/null | awk '/not found/ { print $1 }' | sort -u | tr '\n' ' '
}

check_cv2_gui() {
    local missing
    missing="$(qt_missing_libs || true)"
    if [[ -n "$missing" ]]; then
        warn "OpenCV's Qt window needs system libraries: $missing"
        printf '    Arch:   sudo pacman -S --needed libxcb libxkbcommon-x11 xcb-util-cursor xcb-util-wm xcb-util-keysyms xcb-util-renderutil xcb-util-image\n'
        printf '    Debian: sudo apt install libxcb-cursor0 libxkbcommon-x11-0 libxcb-icccm4 libxcb-image0 libxcb-keysyms1 libxcb-render-util0 libxcb-shape0\n'
    else
        ok "OpenCV GUI plugin dependencies resolve"
    fi
}

download_checkpoints() {
    log "base model checkpoints"
    "$PY" - <<'PY'
import os
from ultralytics import YOLO

# The six models the app offers. Training downloads any of these on demand, but
# fetching them now means the first "Re-train" click works without surprises.
checkpoints = ["yolo11n.pt", "yolov8n.pt", "yolov8s.pt", "yolo11s.pt", "yolo12n.pt", "yolo12s.pt"]
failed = []
for name in checkpoints:
    if os.path.isfile(name) and os.path.getsize(name) > 100_000:
        print(f"  ok    {name} (present)")
        continue
    try:
        YOLO(name)
        print(f"  ok    {name}")
    except Exception as exc:  # network hiccup, renamed asset, ...
        failed.append(name)
        print(f"  warn  {name}: {exc}")
if failed:
    print(f"  warn  {len(failed)} checkpoint(s) will be retried by training: {', '.join(failed)}")
PY
}

# ---------------------------------------------------------------------------
# Build toolchain (JDK 21 + Gradle, both kept inside .gradle-dist)
# ---------------------------------------------------------------------------

configured_jdk() {
    local configured
    configured="$(sed -n 's/^org.gradle.java.home=//p' "$ROOT/gradle.properties" 2>/dev/null | head -n1)"
    if [[ -n "$configured" ]]; then
        if [[ "$configured" == /* ]]; then
            printf '%s' "$configured"
        else
            printf '%s/%s' "$ROOT" "$configured"
        fi
    else
        printf '%s' "$GRADLE_DIST/jdk-21"
    fi
}

ensure_jdk() {
    JDK_PATH="$(configured_jdk)"
    if [[ -x "$JDK_PATH/bin/java" ]] &&
        "$JDK_PATH/bin/java" -version 2>&1 | grep -q 'version "21'; then
        ok "JDK 21 at ${JDK_PATH#"$ROOT"/}"
        return
    fi

    log "downloading Temurin JDK 21"
    mkdir -p "$GRADLE_DIST"
    local tarball="$GRADLE_DIST/jdk21.tar.gz"
    curl -fL --retry 3 --connect-timeout 20 -o "$tarball" \
        "https://api.adoptium.net/v3/binary/latest/21/ga/linux/x64/jdk/hotspot/normal/eclipse" \
        || die "JDK download failed"

    local tmp
    tmp="$(mktemp -d "$GRADLE_DIST/.jdk-XXXXXX")"
    tar -xzf "$tarball" -C "$tmp" || die "could not unpack the JDK"
    local extracted
    extracted="$(find "$tmp" -maxdepth 1 -mindepth 1 -type d -name 'jdk-21*' | head -n1)"
    [[ -n "$extracted" ]] || die "could not find the unpacked JDK"

    [[ "$JDK_PATH" == "$GRADLE_DIST"/* ]] || die "refusing to replace unexpected JDK path: $JDK_PATH"
    rm -rf "$JDK_PATH"
    mkdir -p "$(dirname "$JDK_PATH")"
    mv "$extracted" "$JDK_PATH"
    rm -rf "$tmp" "$tarball"

    "$JDK_PATH/bin/java" -version >/dev/null 2>&1 || die "downloaded JDK is not runnable"
    ok "JDK 21 installed at ${JDK_PATH#"$ROOT"/}"
}

gradle_version() {
    local props="$ROOT/app/gradle/wrapper/gradle-wrapper.properties"
    local url=""
    if [[ -f "$props" ]]; then
        url="$(sed -n 's/^distributionUrl=//p' "$props" | head -n1)"
    fi
    if [[ "$url" =~ gradle-([0-9]+\.[0-9]+(\.[0-9]+)?)-bin\.zip ]]; then
        printf '%s' "${BASH_REMATCH[1]}"
    else
        printf '8.10.2'
    fi
}

ensure_gradle() {
    GRADLE_VERSION="$(gradle_version)"
    GRADLE_BIN="$GRADLE_DIST/gradle-$GRADLE_VERSION/bin/gradle"
    if [[ -x "$GRADLE_BIN" ]]; then
        ok "Gradle $GRADLE_VERSION"
        return
    fi

    log "downloading Gradle $GRADLE_VERSION"
    mkdir -p "$GRADLE_DIST"
    local zip="$GRADLE_DIST/gradle-$GRADLE_VERSION-bin.zip"
    curl -fL --retry 3 --connect-timeout 20 -o "$zip" \
        "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" \
        || die "Gradle download failed"
    unzip -q -o "$zip" -d "$GRADLE_DIST" || die "could not unpack Gradle"
    [[ -x "$GRADLE_BIN" ]] || die "Gradle is not executable at $GRADLE_BIN"
    ok "Gradle $GRADLE_VERSION"
}

build_app() {
    log "desktop app build"
    ensure_jdk
    ensure_gradle

    (
        export JAVA_HOME="$JDK_PATH"
        export PATH="$JDK_PATH/bin:$PATH"
        "$GRADLE_BIN" -p "$ROOT" :app:createDistributable --console=plain --no-daemon
    ) || die "app build failed — see the Gradle output above"

    [[ -x "$BUNDLE/bin/drone-trainer" ]] || die "bundle not found at $BUNDLE"
    ok "bundle built at ${BUNDLE#"$ROOT"/}"
}

install_launcher() {
    log "desktop launcher"
    [[ -x "$BUNDLE/bin/drone-trainer" ]] || die "build the app first (bundle missing)"

    [[ "$INSTALL_DIR" == "$HOME/.local/share/drone-trainer" ]] ||
        die "refusing to remove unexpected install path: $INSTALL_DIR"
    rm -rf "$INSTALL_DIR"
    mkdir -p "$INSTALL_DIR"
    cp -a "$BUNDLE/." "$INSTALL_DIR/"

    mkdir -p "$HOME/.local/bin"
    ln -sfn "$INSTALL_DIR/bin/drone-trainer" "$HOME/.local/bin/drone-trainer"

    mkdir -p "$(dirname "$DESKTOP")"
    cat >"$DESKTOP" <<EOF
[Desktop Entry]
Type=Application
Name=Drone Trainer
Comment=Fine-tune and test a drone detector (drag-drop dataset, re-train, realtime webcam)
Exec=$INSTALL_DIR/bin/drone-trainer
Icon=$INSTALL_DIR/lib/drone-trainer.png
Terminal=false
Categories=Development;Science;Graphics;
Keywords=drone;yolo;darknet;ultralytics;detection;training;webcam;
StartupNotify=true
EOF
    command -v update-desktop-database >/dev/null &&
        update-desktop-database "$HOME/.local/share/applications" >/dev/null 2>&1 || true

    LAUNCHER_INSTALLED=1
    ok "installed $INSTALL_DIR"
    ok "desktop entry $DESKTOP"
    case ":$PATH:" in
        *":$HOME/.local/bin:"*) ok "~/.local/bin is on PATH" ;;
        *) warn "~/.local/bin is not on PATH — use the desktop launcher or ./run-app.sh" ;;
    esac
}

# ---------------------------------------------------------------------------
# Summary
# ---------------------------------------------------------------------------

summary() {
    log "summary"
    printf '  %-18s %s\n' "project" "$ROOT"

    if [[ -x "$PY" ]]; then
        printf '  %-18s %s\n' "python" "$("$PY" -c 'import platform; print(platform.python_version())' 2>/dev/null || echo 'present')"
        printf '  %-18s %s\n' "torch" "$("$PY" -c 'import torch; print(torch.__version__ + (" (CUDA " + torch.version.cuda + ")" if torch.cuda.is_available() else " (CPU)"))' 2>/dev/null || echo 'missing')"
        printf '  %-18s %s\n' "ultralytics" "$("$PY" -c 'import ultralytics; print(ultralytics.__version__)' 2>/dev/null || echo 'missing')"
    else
        printf '  %-18s %s\n' "python" "not installed (--skip-python)"
    fi

    local images labels trained
    images=$(find -L "$ROOT/dataset/images" -maxdepth 1 -type f 2>/dev/null | wc -l || true)
    labels=$(find -L "$ROOT/dataset/labels" -maxdepth 1 -type f 2>/dev/null | wc -l || true)
    trained=$(find "$ROOT/runs" -path '*/weights/best.pt' -type f 2>/dev/null | wc -l || true)
    printf '  %-18s %s images / %s labels\n' "dataset" "$images" "$labels"
    printf '  %-18s %s\n' "trained models" "$trained"

    if (( LAUNCHER_INSTALLED )); then
        printf '  %-18s %s\n' "launcher" "$INSTALL_DIR/bin/drone-trainer"
    else
        printf '  %-18s %s\n' "launcher" "not installed this run"
    fi

    if compgen -G "/dev/video*" >/dev/null; then
        printf '  %-18s %s\n' "camera" "$(compgen -G '/dev/video*' | head -n1) (realtime ready)"
    else
        printf '  %-18s %s\n' "camera" "no /dev/video* — realtime webcam unavailable"
    fi

    if [[ -x /home/kintoki/Documents/darknet/darknet ]]; then
        printf '  %-18s %s\n' "darknet" "present"
    else
        printf '  %-18s %s\n' "darknet" "not installed (optional — YOLOv3-tiny only)"
    fi

    if (( images == 0 )); then
        warn "the active dataset is empty — import one in the app (Dataset → Import HuggingFace)"
    fi
    if (( trained == 0 )); then
        printf '  %-18s %s\n' "next step" "open the app and press Re-train to produce runs/<model>/weights/best.pt"
    fi

    log "done"
    printf '  run the app:  ./run-app.sh        (from source)\n'
    printf '                drone-trainer        (installed launcher)\n'
    if (( ${#WARNINGS[@]} > 0 )); then
        printf '\n  %s warning(s) — see above.\n' "${#WARNINGS[@]}"
    fi
    printf '  installer log: %s\n' "$LOG"
}

# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------

log "Drone Trainer installer"
printf '  project: %s\n' "$ROOT"
printf '  log:     %s\n' "$LOG"

preflight

if (( DO_PYTHON )); then
    ensure_uv
    prepare_venv
    install_python_packages
    verify_python
    check_video_io
    check_cv2_gui
    if (( SKIP_WEIGHTS )); then
        skip "checkpoint download (--skip-weights)"
    else
        download_checkpoints
    fi
else
    skip "Python environment (--skip-python)"
fi

if (( DO_APP )); then
    build_app
    if (( DO_LAUNCHER )); then
        install_launcher
    else
        skip "launcher install (--no-launcher)"
    fi
else
    skip "app build (--skip-app)"
fi

summary
