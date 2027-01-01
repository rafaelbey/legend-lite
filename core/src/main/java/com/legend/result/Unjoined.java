// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.result;

/** A table a command changed whose small files could not be joined after that, and {@code why}: its rows are as the command
 *  left them. */
public record Unjoined(String table, String why) {
}
