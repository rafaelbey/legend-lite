#!/bin/sh
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
#
# THE SQL GENERATION GATE'S ONE RE-RUN COMMAND (the owner's seven-item bar, item 6): core_rust/swap/gate.sh with the
# layer said. From the workspace root:   core_rust/swap/sql_gate.sh [OUT_DIR]
exec "$(dirname "$0")/gate.sh" sql "$@"
