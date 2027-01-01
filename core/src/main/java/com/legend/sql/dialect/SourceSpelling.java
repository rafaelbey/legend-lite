// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.SourceLabels;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;

/**
 * THE DEFINITION OWNS THE SPELLING, on a database whose names fold: each column read is spelled as the source it reads
 * declared the name ({@link SourceLabels}), in each of the statement's query blocks ({@link QueryBlocks}: a statement
 * composed of several lowered ones, the fused verdict statement, holds one alias in two blocks).
 */
final class SourceSpelling extends SqlRewriter {

    @Override
    public SqlQuery rewriteRoot(SqlQuery q) {
        return QueryBlocks.each(q, SourceLabels::of);
    }
}
