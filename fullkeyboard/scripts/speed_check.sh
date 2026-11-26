#!/usr/bin/env bash
# Full keyboard release speed gate (spec س۸). See keyboard/SPEED.md.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
exec python3 -B "$here/speed/speed_guard.py" "$@"
