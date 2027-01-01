// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec.edition;

import com.legend.base.Nullable;
import com.legend.compiler.spec.CrossTypeRule;
import com.legend.compiler.spec.LiteCrossTypeRule;
import com.legend.model.FunctionId;

/**
 * WHAT EACH EDITION MEANS: where the type-checker reads the {@link Edition} (the one-edition program's E-2, 2026-12-01;
 * docs/records/edition-homework/one-edition-census-2026-12-01.md). The type-checker holds its code's edition and asks
 * here, where it types an edition-dependent construct; each answer is an ordinary typed call, or a rule over the
 * typed tree, that means the same in every edition, so nothing after the type-checker needs to know the edition (the
 * planner's interim check of the style's edition went with build 4 of the one-edition program, 2026-12-04:
 * {@link Edition}).
 *
 * <p>One row per construct, never one class per edition (the edition design, section 5): each row is an exhaustive
 * {@code switch} over the three editions with no {@code default}, so an edition added is a compile error in every row
 * until it is answered. (The comparison row still answers through the setting classes it had before E-2, lite's and
 * legend-pure's, moved as they were.) A row changes, or a new one is written, on the user's ruling, with its register
 * row ({@code docs/SEMANTICS_REGISTER.md}). The rows not here yet are the census's (E-3 to E-8): until each moves, its
 * difference is still decided after the type-checker, by the door's plan style.
 */
public final class EditionRules {

    private EditionRules() {
    }

    /** P3: the editions this build installs beyond lite's: the rows the compatibility edge contributes, found as a
     *  service. Lite's edition is the core's own defaults and is never a provider's. */
    private static final java.util.Map<Edition, EditionRows> INSTALLED = installed();

    private static java.util.Map<Edition, EditionRows> installed() {
        java.util.Map<Edition, EditionRows> m = new java.util.EnumMap<>(Edition.class);
        for (EditionRows rows : java.util.ServiceLoader.load(EditionRows.class)) {
            if (rows.edition() == Edition.LITE) {
                throw new IllegalStateException("lite's edition is the core's own: no rows replace it");
            }
            if (m.put(rows.edition(), rows) != null) {
                throw new IllegalStateException("two providers of the " + rows.edition() + " edition's rows");
            }
        }
        return java.util.Collections.unmodifiableMap(m);
    }

    /** {@code edition}'s rows, refused by name where this build does not install that edition. */
    private static EditionRows rows(Edition edition) {
        EditionRows rows = INSTALLED.get(edition);
        if (rows == null) {
            throw new com.legend.error.NotImplementedException("the " + edition.name().toLowerCase(java.util.Locale.ROOT)
                    + " edition is not installed in this build: its rows come with the compatibility edge");
        }
        return rows;
    }

    /** The rows of every edition this build installs beyond lite's (the planner's settling steps read them). */
    public static java.util.Collection<EditionRows> installedRows() {
        return INSTALLED.values();
    }

    /**
     * A COMPARISON ACROSS TYPES (the one equality; the user's ruling of 2026-11-24, "Love it": strict typing is lite's
     * alone), as the type-checker answers it where it types one ({@link CrossTypeRule}): lite's own, a compile error
     * ({@link LiteCrossTypeRule}); another edition's, its rows'.
     */
    public static CrossTypeRule crossTypes(Edition edition) {
        return switch (edition) {
            case LITE -> LiteCrossTypeRule.INSTANCE;
            case PURE, ENGINE -> rows(edition).crossTypes();
        };
    }

    /** THE FUNCTION A CALL IS IN ITS EDITION, for a function whose meaning differs by edition and is no comparison: null
     *  for the call's own; another edition's, its rows'. */
    public static @Nullable FunctionId calledFunction(Edition edition, FunctionId called) {
        return switch (edition) {
            case LITE -> null;
            case PURE, ENGINE -> rows(edition).calledFunctions().get(called);
        };
    }

    /** L4: THE FUNCTION A CALL IS IN ITS EDITION where a fact of its typed arguments holds ({@link EditionRows.Fact}):
     *  null for the call's own -- lite's, and any call whose row's fact does not hold. A fact of the program's types,
     *  decided where the call is typed, never a value. */
    public static EditionRows.@Nullable WhenTyped typedFunction(Edition edition, FunctionId called,
            java.util.List<com.legend.compiler.spec.typed.TypedSpec> args,
            com.legend.compiler.element.type.Type result) {
        return switch (edition) {
            case LITE -> null;
            case PURE, ENGINE -> firstThatHolds(rows(edition).typedFunctions().get(called), args, result);
        };
    }

    private static EditionRows.@Nullable WhenTyped firstThatHolds(
            java.util.@Nullable List<EditionRows.WhenTyped> rows,
            java.util.List<com.legend.compiler.spec.typed.TypedSpec> args,
            com.legend.compiler.element.type.Type result) {
        if (rows == null) {
            return null;
        }
        for (EditionRows.WhenTyped row : rows) {
            if (holds(row.fact(), args, result)) {
                return row;
            }
        }
        return null;
    }

    /** Whether {@code fact} holds of a call with these typed arguments and this result type. */
    private static boolean holds(EditionRows.Fact fact, java.util.List<com.legend.compiler.spec.typed.TypedSpec> args,
            com.legend.compiler.element.type.Type result) {
        com.legend.compiler.spec.typed.@Nullable TypedSpec first = args.isEmpty() ? null : args.get(0);
        return switch (fact) {
            case ALWAYS -> true;
            case FIRST_OPERAND_A_FLOAT -> first != null
                    && first.info().type() == com.legend.compiler.element.type.Type.Primitive.FLOAT;
            case FIRST_OPERAND_A_DATE_TIME -> first != null
                    && first.info().type() == com.legend.compiler.element.type.Type.Primitive.DATE_TIME;
            case FIRST_OPERAND_ALWAYS_EMPTY -> first != null
                    && first.info().multiplicity() instanceof com.legend.compiler.element.type.Multiplicity.Bounded b
                    && b.upper() != null && b.upper() == 0;
            case FIRST_OPERAND_ZERO_OR_ONE -> first != null
                    && first.info().multiplicity() instanceof com.legend.compiler.element.type.Multiplicity.Bounded b
                    && b.lower() == 0 && b.upper() != null && b.upper() == 1;
            case FIRST_OPERAND_A_ROWS_CELLS -> first instanceof com.legend.compiler.spec.typed.TypedCollection cells
                    && cells.rowCells();
            case A_TIE_CAN_STAND -> canHoldATie(result);
        };
    }

    /** A list of this type can hold two equal values of different types: a Number, an abstract Date, Any, or a type
     *  variable (a generic body's list, which its call may fill with any of them). */
    private static boolean canHoldATie(com.legend.compiler.element.type.Type t) {
        return t == com.legend.compiler.element.type.Type.Primitive.NUMBER
                || t instanceof com.legend.compiler.element.type.Type.TypeVar
                || t == com.legend.compiler.element.type.Type.Primitive.DATE
                || t instanceof com.legend.compiler.element.type.Type.ClassType ct
                        && com.legend.compiler.element.type.PlatformTypes.isAny(ct);
    }

    /** A CAST THAT CAN NEVER SUCCEED (two concrete primitives of different kind families, neither a conversion the
     *  product's contract makes), as its edition means it: lite's, the cast, which raises; another edition's, the
     *  core's cast-as-the-database where its rows say so. A fact of the two types, decided where they are known. */
    public static boolean castIsItsOwnFunction(Edition edition, com.legend.compiler.element.type.Type source,
            com.legend.compiler.element.type.Type target) {
        return switch (edition) {
            case LITE -> false;
            case PURE, ENGINE -> rows(edition).impossibleCastIsTheDatabases()
                    && com.legend.compiler.element.type.Type.castNeverSucceeds(source, target);
        };
    }

    /** What a compile check holds of a relational mapping, beyond its names and the structure both upstream
     *  compilers refuse, which the model's build holds in every edition ({@link #mappingChecks}). */
    public enum MappingChecks {
        /** Nothing more: legend-engine 4.145.0 compiles each of the 19 mappings legend-pure refuses by its
         *  structure rules, and types none. */
        NAMES(UpstreamRules.LEGEND_ENGINES, true),
        /** legend-pure's structure rules, which its compiler makes and legend-engine's does not; it types no
         *  relational mapping (legend-pure 5.99.0 over the record's 87 mappings,
         *  docs/records/normalizer-on-demand-2026-12-16/FOLLOW_PURE.md). */
        STRUCTURE(UpstreamRules.LEGEND_PURES, false),
        /** legend-pure's structure rules, and every function written in the relational mapping language typed:
         *  lite's own. */
        STRUCTURE_AND_TYPES(UpstreamRules.BOTH, false);

        private final UpstreamRules upstreamRules;
        private final boolean multiExecutionKeyIsAVariable;

        MappingChecks(UpstreamRules upstreamRules, boolean multiExecutionKeyIsAVariable) {
            this.upstreamRules = upstreamRules;
            this.multiExecutionKeyIsAVariable = multiExecutionKeyIsAVariable;
        }

        /** THE RULES ONLY ONE UPSTREAM COMPILER HOLDS, AND WHICH EDITION HOLDS THEM (the user, 2026-12-19: "Yes on
         *  rules only 1 upstream holds, do the right editions where they exist", answering "I recommend each is held
         *  on that upstream's edition and on lite's own, so Studio's route never refuses what legend-engine compiles.
         *  Where legend-pure has no such construct (a Binding on a mapping line, mapping tests, runtimes),
         *  legend-engine's rule holds everywhere."): legend-engine's own on its edition and lite's, legend-pure's own
         *  on its edition and lite's. A rule both hold, or one the other upstream has no grammar for, is the model's
         *  on every edition and is no row here. The same compile check's other half of its edition's rules: it is
         *  read off the one answer the check asks of the edition ({@link #mappingChecks}), never asked again. */
        public UpstreamRules upstreamRules() {
            return upstreamRules;
        }

        /** Whether A SERVICE'S MULTI EXECUTION TAKES ITS KEY FROM A VARIABLE, where it lists no executions and its
         *  query reads an execution environment: legend-engine's rule, which its compiler holds and lite's edition
         *  does not (so it is none of {@link #upstreamRules}). legend-engine takes the key's name from {@code get}'s
         *  first key and compiles no key but a variable; legend-pure has no service; lite's own code runs a written
         *  key as the execution it names. The ruling and its words: register
         *  {@code multi-execution-written-environment-key}. Read off the same one answer. */
        public boolean multiExecutionKeyIsAVariable() {
            return multiExecutionKeyIsAVariable;
        }
    }

    /** THE CHECKS OF A RELATIONAL MAPPING A COMPILE CHECK OF {@code edition}'s CODE MAKES (the normalizer on
     *  demand, amended 2026-12-18; the user that day: "Agreed on all, including lite query time refusal in engine
     *  mode"; register {@code relational-mapping-type-at-compile}): lite's every one; legend-pure's its structure
     *  rules; legend-engine's none. What an edition does not check is refused when a query first reads it. A store
     *  view, whose columns are written in the same language, follows the same answer (views follow the edition, the
     *  user, 2026-12-19; register {@code views-by-edition}): its columns typed on lite's alone, a column name mapped
     *  twice refused where legend-pure's structure rules are held. Asked by
     *  the type-checker's compile check ({@code SpecCompiler.checkEveryBody}) and by nothing else: the answer
     *  leaves the type-checker as failures, never as a value another layer branches on. The three are written
     *  here, the one place an edition's difference is: no row of the edge's, so no call into a hook. */
    public static MappingChecks mappingChecks(Edition edition) {
        return switch (edition) {
            case LITE -> MappingChecks.STRUCTURE_AND_TYPES;
            case PURE -> MappingChecks.STRUCTURE;
            case ENGINE -> MappingChecks.NAMES;
        };
    }

    /** How two Relations' columns meet in a {@code concatenate}, in {@code edition}'s code. */
    public enum Concatenation {
        /** Position by position, the right's columns taking the left's names: lite's (the user's ruling of 2026-09-05,
         *  batch 72a). */
        BY_POSITION,
        /** Position by position, a column whose name differs from the left's refused: legend-engine's (its concatenate
         *  handler calls legend-pure's {@code _RelationType.canConcatenate}) and legend-pure's. */
        BY_NAME
    }

    /** HOW TWO RELATIONS CONCATENATE in {@code edition}'s code (a legacy TDS by edition,
     *  {@code docs/designs/2026-12-20-legacy-tds-by-edition.md}; the user, 2026-12-20: "Concat yes", and "Go ahead
     *  with both"): lite's by position, legend-engine's and legend-pure's by name. A legacy TDS's {@code concatenate}
     *  is no Relation's: both upstreams leave its columns untyped, so it unites by position in every edition. Register
     *  {@code concatenate-by-edition}. */
    public static Concatenation concatenation(Edition edition) {
        return switch (edition) {
            case LITE -> Concatenation.BY_POSITION;
            case PURE, ENGINE -> Concatenation.BY_NAME;
        };
    }

    /** How a legacy TDS {@code project(set, functions, names)} pairs its column functions with their names, in
     *  {@code edition}'s code. */
    public enum LegacyProjectColumns {
        /** One name for each function, a count that differs refused: lite's. */
        ONE_NAME_EACH,
        /** Paired as legend-engine's {@code meta::pure::tds::project} pairs them, {@code $functions->zip($ids)}: as
         *  many columns as the shorter list holds, the rest of the longer one dropped. */
        ZIPPED
    }

    /** HOW A LEGACY {@code project} PAIRS ITS FUNCTIONS AND NAMES in {@code edition}'s code (the user, 2026-12-20:
     *  "Yes update project to do what they do in upstream editions"): lite's edition refuses counts that differ, the
     *  upstream editions zip them as legend-engine's tds.pure does (legend-engine's TestDomainCompilationFromGrammar
     *  compiles {@code project([a|$a.name], ['a', 'b'])}). Register {@code legacy-project-names-by-edition}. */
    public static LegacyProjectColumns legacyProjectColumns(Edition edition) {
        return switch (edition) {
            case LITE -> LegacyProjectColumns.ONE_NAME_EACH;
            case PURE, ENGINE -> LegacyProjectColumns.ZIPPED;
        };
    }

    /** WHETHER A PATH UNDER ANY PLATFORM PACKAGE NAMES THE PLATFORM'S FUNCTION OF ITS LAST NAME in {@code edition}'s
     *  code: legend-engine's alone, whose compiler drops a package it registers a function in and matches the name that
     *  is left ({@code CompileContext.extractMetaFunctionName}). Legend-pure looks a path up as written, and so does
     *  lite. Register {@code function-package-not-its-own}. */
    public static boolean aPlatformPathIsItsLastName(Edition edition) {
        return switch (edition) {
            case LITE, PURE -> false;
            case ENGINE -> true;
        };
    }

    /** Whose rules of a model a compile check of an edition's code holds, beyond the rules both upstream compilers
     *  hold, which the model's build holds on every edition. */
    public enum UpstreamRules {
        /** legend-engine's own: the rules legend-engine 4.145.0 holds of a model legend-pure 5.99.0 compiles. */
        LEGEND_ENGINES,
        /** legend-pure's own: the rules legend-pure holds of a model legend-engine compiles. */
        LEGEND_PURES,
        /** Both upstreams' own rules: lite's. */
        BOTH
    }

    /** The format a test-data generator written in {@code edition}'s code writes a timestamp in (C13, the one-edition
     *  program's L7, 2026-12-03): lite's the product's text of a date-time, the other editions' as their rows say. */
    public static java.util.List<com.legend.sql.DateFmt> generatedTimestampText(Edition edition) {
        return switch (edition) {
            case LITE -> com.legend.sql.DateFmt.ISO_NANO_Z;
            case PURE, ENGINE -> rows(edition).generatedTimestampText();
        };
    }

    /** The words an execution's activity comment is written in, in {@code edition}'s code (C05, the one-edition
     *  program's L7, 2026-12-03): lite's none (the comment is the execution's id), the other editions' as their rows
     *  say. */
    public static EditionRows.@Nullable TraceWords traceWords(Edition edition) {
        return switch (edition) {
            case LITE -> null;
            case PURE, ENGINE -> rows(edition).traceWords();
        };
    }

    /** THE FUNCTION A COMPARISON IS (step 6B's slice 7, 2026-11-28), for a call of one of lite's comparison families
     *  ({@code lites}): null for lite's own, the call kept; another edition's, its rows'. */
    public static @Nullable FunctionId comparisonFunction(Edition edition, FunctionId lites) {
        return switch (edition) {
            case LITE -> null;
            case PURE, ENGINE -> rows(edition).comparisonFunction(lites);
        };
    }

    /** The function the cast-as-the-database stands for outside a store query: Pure's cast, a node of its own. */
    public static final FunctionId CAST = FunctionId.of(com.legend.builtin.Pure.CAST__ANY_m__T_1);

    /** Pure's own function for one of the core's "as the database" functions (the function it stands for where the
     *  code runs outside any store query); null for any other function. Read off every installed edition's rows. */
    public static @Nullable FunctionId puresOwn(FunctionId asTheDatabase) {
        if (com.legend.builtin.Pure.AT_LEGEND_LITE_CAST_AS_THE_DATABASE.contains(asTheDatabase)) {
            return CAST;
        }
        for (EditionRows rows : INSTALLED.values()) {
            // L4: a typed row's function, as its rows say it is outside a store query
            FunctionId outside = rows.outsideFunctions().get(asTheDatabase);
            if (outside != null) {
                return outside;
            }
        }
        for (EditionRows rows : INSTALLED.values()) {
            for (var e : rows.calledFunctions().entrySet()) {
                if (e.getValue().equals(asTheDatabase)) {
                    return e.getKey();
                }
            }
        }
        return null;
    }
}
