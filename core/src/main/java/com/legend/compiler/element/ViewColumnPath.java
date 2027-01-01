// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.element;

import com.legend.base.Nullable;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.DatabaseDefinition;

/**
 * A view's column being read as what it reads, and the one that read it ({@code before}). Whatever follows a view's
 * columns into what they read steps through {@link #into}: a view whose columns read each other in a ring has an error
 * of its own, and following it never ends.
 */
public record ViewColumnPath(DatabaseDefinition.ViewDefinition.ViewColumnMapping column,
        @Nullable ViewColumnPath before) {

    /** {@code before}, gone on into {@code column} of {@code view}, which {@code db} names. */
    public static ViewColumnPath into(DatabaseDefinition.ViewDefinition.ViewColumnMapping column,
            DatabaseDefinition.ViewDefinition view, String db, @Nullable ViewColumnPath before) {
        for (ViewColumnPath at = before; at != null; at = at.before()) {
            if (at.column() == column) {
                throw readsItself(view, db);
            }
        }
        return new ViewColumnPath(column, before);
    }

    static ModelException readsItself(DatabaseDefinition.ViewDefinition view, String db) {
        return new ModelException(LegendCompileException.Phase.MODEL, "view '" + view.name() + "' of '" + db
                + "' reads its own columns (cyclic view-on-view chain)");
    }
}
