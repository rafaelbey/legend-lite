// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.base.Nullable;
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
 * greps: byte-exact.
 *
 * <p>THE CLASS IT IS THROWN AS IS CHOSEN PER AREA (ruling 73: a refusal never ends as an answer). Main's production
 * Java catches {@link NotImplementedException} at 50 places and {@code RuntimeException} at more, and some of them
 * give a value in the exception's place. Where such a catch stands between an area's refusal and whoever asked
 * (the inventory: {@code port-scratch/stageR/helpers3/catches/SUMMARY.md}, and the tap {@link LiteSwapTrace}), the area
 * is thrown as {@link LiteSwapRefused}, an {@code Error} -- main's own device for the same need
 * ({@code com.legend.base.RunScope.Refused}) -- which no {@code catch (RuntimeException)} takes: {@code deephaven},
 * {@code landing}, {@code deployed-views} ({@code HistoryPlanner.viewAsks} returns null; {@code PlanAllocations},
 * {@code UserCallInliner}, {@code GraphEmission}, {@code StoreResolver}, {@code ClassSources} fall back to another
 * route). No JDK unchecked exception passes those: five of them catch {@code RuntimeException}. The other areas have
 * no such catch on their paths and stay main's {@link NotImplementedException}, which main's doors report by name
 * ({@code LiteV1Api}: kind {@code unsupported}).
 *
 * <p>No state and no native call: the class loads without the Rust library.
 */
public final class LiteSwapRefusal {

    private LiteSwapRefusal() {
    }

    /** An area of the SQL selection's refusals: its census token's name and the ruling that refuses it. */
    public enum Area {
        /** Main's Deephaven dialect and what only it builds. Main's own class (rulings 72 and 73: it keeps
         *  NotImplementedException unless a production path ANSWERS without the token; none was found: driven in
         *  {@code SwapRefusalReadPathsTest}, three catches of main's replace it by another refusal's words on a
         *  deployment whose history target is a Deephaven connection, which main's own query door cannot plan). */
        DEEPHAVEN("deephaven", 71, Thrown.MAINS),
        /** The landing of batches: {@code batchLanding}, {@code icebergLanding}, {@code landingInACatalog},
         *  {@code signsIn}. The JDK's class (ruling 73): {@code HistoryPlanner.viewAsks} ({@code :899}) turned main's
         *  NotImplementedException into "the view asks nothing"; no {@code catch (RuntimeException)} of main's that
         *  ends in a value is on landing's paths (the only chain, {@code AccessPointPlanner.asDeployed:164}, stands
         *  behind the deployed-views refusal of {@code :100}), and the doors that keep a refusal's words
         *  ({@code LiteV1Api.answer}) still take it: measured over every target that meets a landing refusal
         *  (stageR/r3/uoe). As {@link LiteSwapRefused} an HTTP route ended with no answer at all. */
        LANDING("landing", 71, Thrown.JDK),
        /** The views and functions lite deploys: {@code deployedViews}, {@code ofAFunction}, the kept texts. Past every
         *  catch: as a RuntimeException {@code ClassSources.java:1786} drops it, and a door with no plan after it
         *  ({@code MappedProperties.of}) then ANSWERS (driven, {@code SwapRefusalReadPathsTest}); the cost is an HTTP
         *  route that gives no response (driven there too). */
        DEPLOYED_VIEWS("deployed-views", 71, Thrown.PAST_EVERY_CATCH),
        /** The rights an account needs: {@code hasAccounts}, {@code accountRights}. */
        ACCOUNT_RIGHTS("account-rights", 72, Thrown.MAINS),
        /** A query's read of a deployed source ({@code SqlSource.Deployed}): refused by the Rust reader. */
        DEPLOYED_READ("deployed-read", 72, Thrown.MAINS),
        /** A statement rendered again with each value named once: {@code renderNamed}. */
        NAMED_RENDERING("named-rendering", 72, Thrown.MAINS);

        private final String token;
        private final int ruling;
        private final Thrown thrown;

        Area(String token, int ruling, Thrown thrown) {
            this.token = token;
            this.ruling = ruling;
            this.thrown = thrown;
        }

        /** The class the area's refusal is thrown in (ruling 73). */
        public Thrown thrown() {
            return thrown;
        }

        /** Whether the area's refusal is thrown as {@link LiteSwapRefused} (an {@code Error}): a catch of main's
         *  on its paths would give a value in a {@code RuntimeException}'s place (ruling 73). */
        public boolean pastEveryCatch() {
            return thrown == Thrown.PAST_EVERY_CATCH;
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

    /** The class a refusal is thrown in, chosen per area (ruling 73: "an unchecked class the catch does not take
     *  (one of the JDK's if one escapes every such catch, else one class in core_rust)"). */
    public enum Thrown {
        /** Main's own {@link NotImplementedException}: no catch on the area's paths ends in an answer. */
        MAINS(NotImplementedException.class),
        /** The JDK's {@link UnsupportedOperationException}: the catches that would end in an answer name
         *  NotImplementedException, IllegalArgumentException, IllegalStateException or LegendCompileException, and
         *  the doors that keep a refusal's words ({@code catch (RuntimeException)}) still take it. */
        JDK(UnsupportedOperationException.class),
        /** {@link LiteSwapRefused}, an {@code Error}: a {@code catch (RuntimeException)} on the area's paths would
         *  end in an answer or in another refusal's words. */
        PAST_EVERY_CATCH(LiteSwapRefused.class);

        private final Class<? extends Throwable> as;

        Thrown(Class<? extends Throwable> as) {
            this.as = as;
        }

        /** The exception class. */
        public Class<? extends Throwable> as() {
            return as;
        }
    }

    /** The refusal's words: {@code what} (what was asked, as a reader would name it), then the one wording. */
    public static String message(String what, Area area) {
        return what + " is not in the Rust SQL layer yet: refused under the swap [" + area.token()
                + "] (--//core_rust:swap; ruling " + area.ruling() + "); main's Java answers it with the flag unset";
    }

    /** The placed refusal, to throw: {@code throw LiteSwapRefusal.of(...)}. For an area that is
     *  {@linkplain Area#pastEveryCatch() thrown past every catch} this never returns: it throws the
     *  {@link LiteSwapRefused} itself (an {@code Error} is not this method's type), and the caller's {@code throw}
     *  is what tells the compiler that nothing follows. */
    public static RuntimeException of(String what, Area area) {
        return thrown(message(what, area), area, true);
    }

    /** A refusal of the Rust library's that crossed the seam with {@code message}: the class its area is thrown as,
     *  or null when the text holds no census token (an ordinary refusal: the seam's kind decides). */
    public static @Nullable RuntimeException crossing(@Nullable String message) {
        if (message == null) {
            return null;
        }
        for (Area area : Area.values()) {
            if (message.contains("refused under the swap [" + area.token() + "]")) {
                return thrown(message, area, false);   // the tap saw it cross (LiteRefusal)
            }
        }
        return null;
    }

    private static RuntimeException thrown(String message, Area area, boolean tapped) {
        if (tapped) {
            LiteSwapTrace.seen(area.thrown().as().getName(), message);
        }
        return switch (area.thrown()) {
            case PAST_EVERY_CATCH -> throw new LiteSwapRefused(message);
            case JDK -> new UnsupportedOperationException(message);
            case MAINS -> new NotImplementedException(message);
        };
    }

    /** A LOUD TEMPORARY (stage R, step R2): what main's callers may hand the seam since e1ec68ff6f that the Rust
     *  layer would otherwise answer wrongly or not at all, said by name; step R3's replay ends each. */
    public static IllegalStateException notReplayed(String what) {
        return new IllegalStateException(what + " is not replayed yet (stage R, R3)");
    }
}
