#!/usr/bin/env bash
# Launch the Drone Trainer desktop app.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
GRADLE="$ROOT/.gradle-dist/gradle-8.10.2/bin/gradle"

if [ ! -x "$GRADLE" ]; then
  # fall back to the project wrapper / system gradle
  GRADLE="$ROOT/app/gradlew"
  chmod +x "$GRADLE" 2>/dev/null || true
fi

cd "$ROOT/app"
exec "$GRADLE" run
