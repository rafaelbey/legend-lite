// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.builtin.EngineHandlers;
import com.legend.builtin.TdsLegacy;
import com.legend.compiler.ResolvedNames;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.ValueSpecification;

import java.util.function.Predicate;

/**
 * CODE WHOSE PLATFORM PATHS ARE THEIR LAST NAMES, as legend-engine reads a call ({@code
 * EditionRules.aPlatformPathIsItsLastName}): a call of a path nothing is declared at, its package one a platform
 * function is registered in, is the call of the path's last name. The code is read so whole, when the type-checker takes
 * it up: a checker reads the name of a call inside its argument (a sort's direction, a window's {@code over}, a fold's
 * {@code add}) before that call is typed.
 */
final class PlatformPaths {

    private PlatformPaths() {
    }

    /** {@code code}, itself where no call in it is renamed. {@code declared}: whether anything is declared at a path. */
    static ValueSpecification byLastName(ValueSpecification code, Predicate<String> declared) {
        ValueSpecification read = code.mapChildren(c -> byLastName(c, declared));
        return read instanceof AppliedFunction call ? called(call, declared) : read;
    }

    private static AppliedFunction called(AppliedFunction call, Predicate<String> declared) {
        String name = ResolvedNames.full(call) ? EngineHandlers.lastNameReadAt(call.function()) : null;
        if (name == null || declared.test(call.function()) || heldByLite(call)) {
            return call;
        }
        AppliedFunction named = Calls.renamed(call, name, call.parameters());
        return !ResolvedNames.referents(named).isEmpty() || heldByLite(named) ? named : call;
    }

    /** Whether lite has what {@code call} names with no declaration of it: a form of the language, or one of the legacy
     *  TDS functions. */
    private static boolean heldByLite(AppliedFunction call) {
        return ResolvedNames.form(call).isPresent() || TdsLegacy.names(call);
    }
}
