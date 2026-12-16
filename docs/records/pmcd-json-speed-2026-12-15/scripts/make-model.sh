#!/usr/bin/env bash
# The benchmark model of docs/records/pmcd-json-speed-2026-12-15: every project's Pure text but the timeseries
# project's (the engine module's grammarToJson refuses its type parameters), one file after another, each followed by a
# newline. At main e8998ac9 it is 3,158,582 bytes, SHA-1 6bcb0b9a93658cac240c848c3e23b8ff5451b42d.
#   tools: run from the repository's root; writes the model to the path given.
set -euo pipefail
out="${1:?usage: make-model.sh <out.pure>}"
for f in projects/*/*.pure; do
  case "$f" in projects/timeseries/*) continue;; esac
  cat "$f"
  echo
done > "$out"
