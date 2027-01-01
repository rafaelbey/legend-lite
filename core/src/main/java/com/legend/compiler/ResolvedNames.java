// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler;

import com.legend.protocol.spec.AppliedFunction;

import java.util.List;

/**
 * The full names a RESOLVED call names — the one reading of the resolver's
 * output every front-door pass shares: an exact FQN names itself; a bare
 * call carries its record ({@code AppliedFunction.referents}): the program's
 * functions and the platform's, worked out ONCE — by the resolver for a parsed
 * call, by {@code compiler.spec.Calls} for a built one (L7 "resolve once",
 * 2026-10-10; the ledger's PARK-5: until then this class re-derived the
 * platform's names from the spelling, through the bare-name rule, at every
 * read). An empty record on a bare spelling is a call nothing declares. No
 * pass matches a spelling or reads imports on its own.
 */
public final class ResolvedNames {

    private ResolvedNames() {
    }

    public static List<String> referents(AppliedFunction af) {
        return full(af) ? List.of(af.function()) : af.referents();
    }

    /** Whether the call is written with a full name, which is its own one referent: what a read asked of every
     *  call the typer types tests, so that it reads the name in place and makes no list of it. */
    public static boolean full(AppliedFunction af) {
        return full(af.function());
    }

    public static boolean full(String function) {
        return function.contains("::");
    }

    /** Whether the call names a declared native among its referents — not a form with no signature, a user
     *  function or a property probe. */
    public static boolean namesADeclaredNative(AppliedFunction af) {
        if (full(af)) {
            return declaredNative(af.function());
        }
        for (String fqn : af.referents()) {
            if (declaredNative(fqn)) {
                return true;
            }
        }
        return false;
    }

    private static boolean declaredNative(String fqn) {
        return !com.legend.builtin.Pure.nativeFunctionsAt(fqn).isEmpty();
    }

    /** Whether the call names {@code fqn} (exactly, or among its referents). */
    public static boolean names(AppliedFunction af, String fqn) {
        return referents(af).contains(fqn);
    }

    /** {@link #names(AppliedFunction, String)} of a call known by its names alone. */
    public static boolean names(String function, List<String> referents, String fqn) {
        return full(function) ? function.equals(fqn) : referents.contains(fqn);
    }

    /** The language form a call IS (build rebuild Phase 3): the form owning a full name the call resolves to (its
     *  referents: the exact FQN, or a bare name's — beside a referent no form owns, the argument types decide:
     *  ReceiverOwnedFunctions). A full name no form owns is read as written (the lite desugar's exact spellings); a bare
     *  name with no referent at all, by its spelling — the form's own syntax; a bare name whose referents no form owns
     *  is no form, whatever its spelling. */
    public static java.util.Optional<com.legend.platform.CoreFn> form(AppliedFunction af) {
        return form(af.function(), af.referents());
    }

    /** {@link #form(AppliedFunction)} of a call known by its names alone. */
    public static java.util.Optional<com.legend.platform.CoreFn> form(String function, List<String> referents) {
        if (full(function)) {
            // a full name is its own one referent
            java.util.Optional<com.legend.platform.CoreFn> owner = com.legend.platform.CoreFn.owning(function);
            if (owner.isPresent()) {
                return owner;
            }
        } else {
            for (String fqn : referents) {
                java.util.Optional<com.legend.platform.CoreFn> owner = com.legend.platform.CoreFn.owning(fqn);
                if (owner.isPresent()) {
                    return owner;
                }
            }
            if (!referents.isEmpty() && !referents.contains(function)) {
                return java.util.Optional.empty();
            }
        }
        return com.legend.platform.CoreFn.of(function);
    }
}
