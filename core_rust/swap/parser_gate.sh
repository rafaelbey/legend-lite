#!/bin/sh
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
#
# THE PARSER GATE'S ONE RE-RUN COMMAND (the owner's seven-item bar, item 6; docs/rust-port/PHASE3_SHIM_DESIGN.md,
# rulings 63-65): core_rust/swap/gate.sh with the layer said -- the steps, the environment (BAZEL, BAZEL_ARGS,
# PARSER_GATE_BENCH=0) and the exit code are described there and are what this script has always had.
# From the workspace root:   core_rust/swap/parser_gate.sh [OUT_DIR]
exec "$(dirname "$0")/gate.sh" parser "$@"
