#!/usr/bin/env bash
# test.sh — the full cold suite (docs/agents-dev.md, "Landing").
set -euo pipefail
cd "$(dirname "$0")"
exec ./agent-scripts/check-all.sh --rerun
