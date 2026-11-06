#!/usr/bin/env bash
set -euo pipefail
if [ -f /tmp/qf_visual_backend.pid ]; then
  kill "$(cat /tmp/qf_visual_backend.pid)" 2>/dev/null || true
  rm -f /tmp/qf_visual_backend.pid
fi
pkill -f 'control-plane-0.1.0-SNAPSHOT.jar' 2>/dev/null || true
