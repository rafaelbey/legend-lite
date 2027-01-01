// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.error;

/** What a command is given to go on where a refusal stopped it, as the refusal's sentence names it. The command line and Python
 *  each write their own spelling in its place. */
public enum Way {
    /** A dataset whose file, or a view whose rows, may be none. */
    MAY_BE_EMPTY,
    /** Columns that a file may lack. */
    MAY_BE_MISSING,
    /** The delivery's own id. */
    REQUEST,
    /** A refresh whose barrier does not hold, landed all the same. */
    IGNORE_BARRIER;

    /** As the command's document has it, of {@code of}, the dataset or the columns. */
    public String member(String of) {
        return switch (this) {
            case MAY_BE_EMPTY -> "\"mayBeEmpty\": [\"" + of + "\"]";
            case MAY_BE_MISSING -> "\"mayBeMissing\": [\"" + of.replace(", ", "\", \"") + "\"]";
            case REQUEST -> "\"request\"";
            case IGNORE_BARRIER -> "\"barrier\": \"ignore\"";
        };
    }
}
