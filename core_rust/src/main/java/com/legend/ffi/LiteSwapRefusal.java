// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.error.NotImplementedException;

/**
 * THE PLACED REFUSALS OF THE SQL SELECTION, on the Java side (stage R, 2027-01-01;
 * docs/rust-port/PHASE3_SHIM_DESIGN.md section 10, rulings 71 and 72). Main at e1ec68ff6f has six areas the Rust SQL
 * layer does not: the Deephaven dialect, the landing of batches and the deployed views (ruling 71), the account
 * rights, the read of a deployed source and the named rendering (ruling 72). The owner's rulings: the swap under Java
 * is temporary and never a production state, so each is REFUSED under it, in one wording, and listed, not ported;
 * main's Java answers with the flag unset.
 *
 * <p>One wording, one place on each side: {@code <what> is not in the Rust SQL layer yet: refused under the swap
 * [<area>] (--//core_rust:swap; ruling <n>); main's Java answers it with the flag unset} -- here for what the shadows
 * and the seam's writer meet, in Rust {@code lite_sql::swap_refusal} for what the MIR's reader meets (its text crosses
 * the seam as the kind {@code NOT_IMPLEMENTED}). The token {@code refused under the swap [<area>]} is what the census
 * greps: byte-exact. Thrown as main's own {@link NotImplementedException}, the class main's callers catch around a
 * database that is not implemented ({@code CapabilityMatrix}, a build action under the swap, among them).
 *
 * <p>No state and no native call: the class loads without the Rust library.
 */
public final class LiteSwapRefusal {

    private LiteSwapRefusal() {
    }

    /** An area of the SQL selection's refusals: its census token's name and the ruling that refuses it. */
    public enum Area {
        /** Main's Deephaven dialect and what only it builds. */
        DEEPHAVEN("deephaven", 71),
        /** The landing of batches: {@code batchLanding}, {@code icebergLanding}, {@code landingInACatalog},
         *  {@code signsIn}. */
        LANDING("landing", 71),
        /** The views and functions lite deploys: {@code deployedViews}, {@code ofAFunction}, the kept texts. */
        DEPLOYED_VIEWS("deployed-views", 71),
        /** The rights an account needs: {@code hasAccounts}, {@code accountRights}. */
        ACCOUNT_RIGHTS("account-rights", 72),
        /** A query's read of a deployed source ({@code SqlSource.Deployed}): refused by the Rust reader. */
        DEPLOYED_READ("deployed-read", 72),
        /** A statement rendered again with each value named once: {@code renderNamed}. */
        NAMED_RENDERING("named-rendering", 72);

        private final String token;
        private final int ruling;

        Area(String token, int ruling) {
            this.token = token;
            this.ruling = ruling;
        }

        /** The area's name inside the census token's brackets. */
        public String token() {
            return token;
        }

        /** The owner's ruling that refuses it. */
        public int ruling() {
            return ruling;
        }
    }

    /** The refusal's words: {@code what} (what was asked, as a reader would name it), then the one wording. */
    public static String message(String what, Area area) {
        return what + " is not in the Rust SQL layer yet: refused under the swap [" + area.token()
                + "] (--//core_rust:swap; ruling " + area.ruling() + "); main's Java answers it with the flag unset";
    }

    /** The placed refusal, to throw: {@code throw LiteSwapRefusal.of(...)}. */
    public static NotImplementedException of(String what, Area area) {
        String message = message(what, area);
        LiteSwapTrace.seen("com.legend.error.NotImplementedException", message);
        return new NotImplementedException(message);
    }

    /** A LOUD TEMPORARY (stage R, step R2): what main's callers may hand the seam since e1ec68ff6f that the Rust
     *  layer would otherwise answer wrongly or not at all, said by name; step R3's replay ends each. */
    public static IllegalStateException notReplayed(String what) {
        return new IllegalStateException(what + " is not replayed yet (stage R, R3)");
    }
}
