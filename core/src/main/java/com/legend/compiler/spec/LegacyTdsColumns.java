package com.legend.compiler.spec;

import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.CompileKind;
import com.legend.error.ErrorRecord;
import com.legend.error.TypeInferenceException;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A LEGACY TDS's columns, named by strings ({@code docs/designs/2026-12-20-legacy-tds-by-edition.md}). legend-engine's
 * {@code TabularDataSet} has no column types, so a wrong name in a legacy call is an error it raises when the query
 * runs ({@link CompileKind#LEGACY_TDS_COLUMN}, raised at run). Each legacy TDS call types its relation form with its
 * SOURCES watched ({@link Typer#typingOnce}): the relations it names columns of (a join's two, any other call's one).
 * Each source is typed once, the first time the form meets it, and its typing kept; an error typing it is the source's
 * own and is never this call's (a Relation's {@code $r.nope}, a {@code select} of a column its table lacks). A column the call writes as a string that a source, a legacy TDS, lacks
 * is refused in that kind; over a Relation, a missing column is the model's error, as in every edition (the legacy
 * calls are legend-engine's over a TabularDataSet alone). The compile check holds the kind in the edition that types
 * every body in full, and leaves it to the first query in the others ({@code SpecCompiler.checkEveryBody}). The typing
 * is the same in every edition.
 */
final class LegacyTdsColumns {

    private LegacyTdsColumns() {
    }

    /** The relations a legacy TDS call names columns of, each by its own node: those typed, as typed, and those whose
     *  typing raised (their error is their own). */
    record Sources(java.util.IdentityHashMap<ValueSpecification, TypedSpec> typed, Set<ValueSpecification> raised) {
        /** None yet: sources the typer fills as the call's form meets them ({@link Typer#typingOnce}). */
        static Sources watched() {
            return new Sources(new java.util.IdentityHashMap<>(),
                    java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()));
        }
    }

    /** {@code typing}'s answer, {@code legacy}'s relation form, a legacy TDS's ({@link #legacyTds}), its first {@code
     *  sources} arguments watched, each typed once ({@link Typer#typingOnce}): a column {@code legacy} names by a string
     *  and a source lacks, refused as a legacy TDS's ({@link CompileKind#LEGACY_TDS_COLUMN}). */
    static TypedSpec typed(Typer t, AppliedFunction legacy, int sources, Supplier<TypedSpec> typing) {
        Sources watched = Sources.watched();
        TypedSpec result;
        try {
            result = t.typingOnce(legacy.parameters().subList(0, sources), watched, typing);
        } catch (TypeInferenceException e) {
            throw asLegacy(legacy, watched, e);
        }
        // the relation a legacy TDS call returns is a legacy TDS, as its upstream declaration says (over a legacy TDS,
        // or over objects it projects); over a Relation, lite's own spelling of the call (legend-engine has none over
        // one), a Relation, so a call after it names a column the Relation lacks as the model's error
        return overARelation(watched) ? result : legacyTds(result);
    }

    /** Whether one of {@code sources}, typed, is a relation that is no legacy TDS. */
    private static boolean overARelation(Sources sources) {
        for (TypedSpec source : sources.typed().values()) {
            if (Type.schemaView(source.info().type()) != null && !Type.isLegacyTds(source.info().type())) {
                return true;
            }
        }
        return false;
    }

    /** {@code result}, a call to {@code f}, as a legacy TDS's where {@code f} is declared to return a {@code
     *  TabularDataSet} or one of its subtypes (a {@code TableTDS}), whatever lite types the call as: a body inlined, a
     *  table reference ({@code tableToTDS}). The one rule for a declared TDS; a call over a Relation leaves it a
     *  Relation ({@link #typed}), but a declared TDS is a TDS. */
    static TypedSpec asDeclared(com.legend.compiler.element.ModelContext ctx,
            com.legend.compiler.element.TypedFunction f, TypedSpec result) {
        if (!TdsErasure.isTds(ctx, f.returnType())) {
            return result;
        }
        Type declared = f.returnType();
        ExprType tds = legacyTds(result.info(), declared instanceof Type.ClassType c ? c.fqn()
                : declared instanceof Type.GenericType g ? g.rawFqn()
                : com.legend.compiler.element.type.PlatformTypes.TABULAR_DATA_SET);
        return tds == result.info() ? result : result.withInfo(tds);
    }

    /** {@code s}, where it is a table, as a legacy TDS's ({@code TabularDataSet<schema>}, {@link Type#legacyTdsOf}):
     *  what a legacy TDS call makes, as its upstream declaration says. */
    static TypedSpec legacyTds(TypedSpec s) {
        ExprType tds = legacyTds(s.info());
        return tds == s.info() ? s : s.withInfo(tds);
    }

    /** {@code e}, where it is a table's, as a legacy TDS's ({@code TabularDataSet<schema>}). */
    static ExprType legacyTds(ExprType e) {
        return legacyTds(e, com.legend.compiler.element.type.PlatformTypes.TABULAR_DATA_SET);
    }

    /** {@code e}, where it is a table's, as a legacy TDS's of the class {@code tdsFqn}; a legacy TDS's already, as it
     *  is. */
    static ExprType legacyTds(ExprType e, String tdsFqn) {
        if (Type.relationSchema(e.type()) == null || Type.isLegacyTds(e.type())) {
            return e;
        }
        return new ExprType(Type.legacyTdsOf(e.type(), tdsFqn), e.multiplicity());
    }

    /** {@code e}, a legacy TDS's refusal where it is a missing column {@code legacy} names by a string and one of its
     *  {@code sources}, a legacy TDS typed, lacks; else itself: a source's own error (one whose typing raised) is never
     *  relabeled, nor a Relation's missing column. */
    private static TypeInferenceException asLegacy(AppliedFunction legacy, Sources sources, TypeInferenceException e) {
        if (!sources.raised().isEmpty()) {
            return e;   // the error came out of a source's own typing
        }
        // the missing column's record, through the frames and the causes it was raised under (the kernel's "in call
        // to ..., argument n" re-raises with it as the cause)
        ErrorRecord r = null;
        for (Throwable c = e; c != null && r == null; c = c.getCause()) {
            if (c instanceof com.legend.error.LegendError le && le.record() != null && le.record().values().size() >= 2
                    && (le.record().code() == CompileKind.COLUMN_UNKNOWN
                            || le.record().code() == CompileKind.ROW_COLUMN_UNKNOWN)) {
                r = le.record();
            }
        }
        if (r == null) {
            return e;
        }
        String column = r.values().get(0);
        // the column is the call's own where the call names it by a string in its own arguments, outside its sources
        // (its column names, its specs, a getter in its lambdas), and no column read by name there mentions it (a
        // row's property, a column spec: a relation's own read, refused by its own rule)
        Set<String> named = new java.util.HashSet<>();
        Set<String> read = new java.util.HashSet<>();
        for (ValueSpecification argument : legacy.parameters()) {
            strings(argument, sources, named);
            mentions(argument, sources, read);
        }
        String bare = TdsDesugars.stripQuotes(column);
        if (!(named.contains(column) || named.contains(bare)) || read.contains(column) || read.contains(bare)) {
            return e;
        }
        // whose the missing column is: the call's own name, where a source it names columns of lacks it (a join's
        // key its right source lacks as well as its left)
        for (TypedSpec source : sources.typed().values()) {
            if (Type.isLegacyTds(source.info().type()) && Type.schemaView(source.info().type()) instanceof
                    Type.RelationType row && !row.isLateBound()
                    && row.columns().stream().noneMatch(c -> c.name().equals(column)
                            || TdsDesugars.stripQuotes(c.name()).equals(bare))) {
                return new TypeInferenceException(CompileKind.LEGACY_TDS_COLUMN, List.of(column, r.values().get(1)));
            }
        }
        return e;
    }

    /** The strings written anywhere in {@code vs} outside the {@code sources}, as written and with their quotes
     *  stripped. */
    private static void strings(ValueSpecification vs, Sources sources, Set<String> into) {
        if (sources.typed().containsKey(vs)) {
            return;
        }
        if (vs instanceof CString s) {
            into.add(s.value());
            into.add(TdsDesugars.stripQuotes(s.value()));
            return;
        }
        for (ValueSpecification child : vs.children()) {
            strings(child, sources, into);
        }
    }

    /** The columns {@code vs} reads by name anywhere outside the {@code sources}: a property read ({@code $r.nope}) and
     *  a column spec ({@code ~nope}), as written and with their quotes stripped. */
    private static void mentions(ValueSpecification vs, Sources sources, Set<String> into) {
        if (sources.typed().containsKey(vs)) {
            return;
        }
        String name = vs instanceof com.legend.protocol.spec.AppliedProperty p ? p.property()
                : vs instanceof com.legend.protocol.spec.ColSpec c ? c.name() : null;
        if (name != null) {
            into.add(name);
            into.add(TdsDesugars.stripQuotes(name));
        }
        for (ValueSpecification child : vs.children()) {
            mentions(child, sources, into);
        }
    }
}
