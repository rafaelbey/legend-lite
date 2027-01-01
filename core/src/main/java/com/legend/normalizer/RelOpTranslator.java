package com.legend.normalizer;

import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.BodyBuilder;
import com.legend.builtin.DynaFn;
import com.legend.builtin.Pure;
import com.legend.error.CatalogFeature;
import com.legend.error.UnsupportedMappingException;
import com.legend.model.ComparisonOp;
import com.legend.model.JoinChainElement;
import com.legend.model.LogicalOp;
import com.legend.model.RelationalOperation;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
/**
 * Legacy {@link RelationalOperation} trees &rarr; Pure value expressions —
 * extracted from the MappingNormalizer god class (AUDIT_2026_07 §16 seam b).
 *
 * <p>One is made for the rows in reach: a row's lines, or a join's condition, are all written with the same one.
 */
final class RelOpTranslator {

    private final BodyBuilder b;
    /** The row each table in reach is read from. */
    private final Map<String, TypedSpec> tables;
    /** The slot of {@link #row} each table joined to it is read from. */
    private final Map<String, String> slots;
    /** What a join's condition reads as {@code {target}}; null outside one. */
    private final @com.legend.base.Nullable TypedSpec target;
    /** The pipeline's row, whose slots the end of a chain is read from; null in a join's own condition. */
    private final @com.legend.base.Nullable TypedSpec row;
    /** What the surrounding join pipeline knows: its ambiguous tables, its slots. */
    private final PipelineView pipeline;

    RelOpTranslator(BodyBuilder b, Map<String, TypedSpec> tables, @com.legend.base.Nullable TypedSpec target,
            @com.legend.base.Nullable TypedSpec row, PipelineView pipeline) {
        this(b, tables, Map.of(), target, row, pipeline);
    }

    RelOpTranslator(BodyBuilder b, Map<String, TypedSpec> tables, Map<String, String> slots,
            @com.legend.base.Nullable TypedSpec target, @com.legend.base.Nullable TypedSpec row,
            PipelineView pipeline) {
        this.b = b;
        this.tables = tables;
        this.slots = slots;
        this.target = target;
        this.row = row;
        this.pipeline = pipeline;
    }

    /** The same, {@code table} read from {@code from}. */
    RelOpTranslator with(String table, TypedSpec from) {
        Map<String, TypedSpec> inside = new LinkedHashMap<>(tables);
        inside.put(table, from);
        return new RelOpTranslator(b, inside, slots, target, row, pipeline);
    }

    /** The row {@code table} is read from; null where it is not in reach. */
    private @com.legend.base.Nullable TypedSpec rowOf(String table) {
        TypedSpec given = tables.get(table);
        String slot = given == null ? slots.get(table) : null;
        return slot == null ? given : b.read(java.util.Objects.requireNonNull(row, "a slot is its row's"), slot);
    }

    /** The tables in reach. */
    private Set<String> inReach() {
        Set<String> names = new java.util.LinkedHashSet<>(tables.keySet());
        names.addAll(slots.keySet());
        return names;
    }

    /** The engine's hashing dynafunctions → upstream's {@code hash(String, HashType)}. */
    private static final Map<DynaFn, String> DYNA_HASH_TYPES =
            Map.of(DynaFn.MD5, "MD5", DynaFn.SHA1, "SHA1", DynaFn.SHA256, "SHA256");

    /** The registry entry of a mapping-expression call, or null when the engine
     *  registers no dynafunction of that name (a plain pure function call). */
    static @com.legend.base.Nullable DynaFn dyna(RelationalOperation.FunctionCall call) {
        return DynaFn.of(call.name()).orElseGet(MissProbe::miss);
    }

    /** The end of a hoisted chain: its last join step's {@code slot}, the {@code table} that reads, and what that is,
     *  known where an expression reads another table's column there. */
    record Hoisted(String slot, String table, @com.legend.base.Nullable StoreRelation end) {
    }

    /** What the surrounding pipeline exposes to expression translation. */
    interface PipelineView {
        Set<String> ambiguousTables();

        boolean hasSlots();

        /** Where the hoisted join steps of {@code chain}, written from {@code db}, end; loud if there are none. */
        Hoisted hoisted(@com.legend.base.Nullable String db, List<JoinChainElement> chain);

        /** Whether this translation expands a MAPPING or lifts a store VIEW (E.5, LiftedViews). Each has a record
         *  that checked the model first (MappingReferences; compiler.element.ViewRecord), and a shape lite cannot
         *  write yet is a gap in both ({@link #gap}). They differ in one place, a {@code {target}} outside a join's
         *  condition: a mapping's record refuses it, so meeting it here is a bug; a view's is legend-engine's to
         *  compile, so it is a gap. */
        boolean expandsMapping();

        /** The section the translated text is written in: the mapping's, or in the view lift the view's database's. */
        SynthesizedNames.Section names();

        /** Outside any pipeline, in a mapping's expansion ({@code mapping}) or in the view lift (a view's join
         *  conditions): nothing is ambiguous, no slots exist. */
        static PipelineView outside(boolean mapping, SynthesizedNames.Section names) {
            return new PipelineView() {
                @Override public Set<String> ambiguousTables() {
                    return Set.of();
                }
                @Override public boolean hasSlots() {
                    return false;
                }
                @Override public Hoisted hoisted(@com.legend.base.Nullable String db,
                        List<JoinChainElement> chain) {
                    throw new IllegalStateException("no pipeline slots in this context");
                }
                @Override public boolean expandsMapping() {
                    return mapping;
                }
                @Override public SynthesizedNames.Section names() {
                    return names;
                }
            };
        }
    }

    /** A shape lite cannot translate yet: a gap of lite's, never the model's error. A mapping's expansion is refused
     *  with it when a query needs the mapping (the normalizer on demand, 2026-12-16; register S1); a view's lift
     *  keeps it as the view's wall, met where a mapping or a query reads the view (views follow the edition,
     *  2026-12-19: until then a view's gap was a model error, failing every build of the model). */
    static UnsupportedMappingException gap(String reason) {
        return new UnsupportedMappingException(reason);
    }

    static void collectTablesIn(RelationalOperation op, Set<String> sink) {
        if (op.navigatesJoin()) {
            throw gap("JoinNavigation inside expression");
        }
        sink.addAll(op.tables());
    }

    /** {@code table}'s {@code column}, read from {@code defaultTable} where the table is not in reach. */
    TypedSpec columnRead(String table, String column, String defaultTable) {
        TypedSpec base = rowOf(table);
        if (base == null && pipeline.ambiguousTables().contains(table)) {
            throw ambiguousTableRef(table, column);
        }
        if (base == null) base = rowOf(defaultTable);
        if (base == null) {
            // a read of a table the mapping never joins: legend-engine compiles it, so in a mapping it is a gap of
            // lite's, refused when a query needs it (the normalizer on demand, 2026-12-16)
            String reason = "No row variable in scope for table '" + table
                  + "'; available=" + inReach();
            throw gap(reason);
        }
        return b.read(base, column);
    }

    /** A value a property or a view's column maps to, or one a {@code case} or an {@code if} chooses. The store's {@code sqlNull()} is no
     *  value there, Pure's {@code []}: read as the instance of a class it is declared to answer, it gives the choice no
     *  type but {@code Any}, whose value is a document and whose null is one too. */
    TypedSpec value(RelationalOperation op) {
        return isNull(op) ? b.none() : translate(op);
    }

    /** {@code op}, the value of a Boolean property, with the strings 'true' and 'false' it comes to as the truths they
     *  spell: legend-engine keeps the strings in its SQL and reads its answer as the property's type. Any other string
     *  stays, and the type-checker refuses it. */
    static RelationalOperation truths(RelationalOperation op) {
        return switch (op) {
            case RelationalOperation.Literal lit -> "true".equals(lit.value()) ? new RelationalOperation.Literal(true)
                    : "false".equals(lit.value()) ? new RelationalOperation.Literal(false) : lit;
            case RelationalOperation.Group g -> new RelationalOperation.Group(truths(g.inner()));
            case RelationalOperation.JoinNavigation nav when nav.terminal() != null ->
                    new RelationalOperation.JoinNavigation(nav.databaseName(), nav.chain(), truths(nav.terminal()));
            case RelationalOperation.FunctionCall call -> {
                DynaFn fn = dyna(call);
                int size = call.args().size();
                if (!(fn == DynaFn.GROUP && size == 1 || fn == DynaFn.IF && size == 3
                        || fn == DynaFn.CASE && size >= 3 && size % 2 == 1)) {
                    yield call;
                }
                List<RelationalOperation> args = new java.util.ArrayList<>(call.args());
                for (int i = 0; i < size; i++) {
                    // what a choice answers: after each condition, and in the end
                    if (fn == DynaFn.IF ? i > 0 : i % 2 == 1 || i == size - 1) {
                        args.set(i, truths(args.get(i)));
                    }
                }
                yield new RelationalOperation.FunctionCall(call.name(), args);
            }
            default -> op;
        };
    }

    /** Whether {@code op} is the store's {@code sqlNull()}. */
    static boolean isNull(RelationalOperation op) {
        RelationalOperation inner = op;
        while (inner instanceof RelationalOperation.Group g) {
            inner = g.inner();
        }
        return inner instanceof RelationalOperation.FunctionCall call && dyna(call) == DynaFn.SQL_NULL;
    }

    /**
     * DYNA-WIDE MULTIPLICITY CONVENTION: inside a dynafunction call's
     * ARGUMENTS, a column reference is an SQL scalar — nullable and
     * null-propagating — so an optional column read conforms by EMISSION
     * (toOne; erasure at lowering). Without this, one [0..1] column
     * infects the whole arithmetic chain with [*] and scalar signatures
     * (substring, minus, ...) reject the synthesized mapping body.
     * Comparisons/logical ops do NOT route here — their optionality
     * semantics are their own.
     */
    private List<TypedSpec> translateArgs(RelationalOperation.FunctionCall call) {
        List<TypedSpec> args = new ArrayList<>(call.args().size());
        for (RelationalOperation arg : call.args()) {
            TypedSpec value = translate(arg);
            args.add(isScalar(arg) ? b.one(value) : value);
        }
        return args;
    }

    /** Whether {@code op} is a column read as an SQL scalar, whose null is SQL's to answer for. A join's own condition,
     *  the one with a target and no row, stays as written: join-key extraction reads its bare columns. */
    private boolean isScalar(RelationalOperation op) {
        return (target == null || row != null)
                && (op instanceof RelationalOperation.ColumnRef || op instanceof RelationalOperation.TargetColumnRef);
    }

    /** The operands of {@code call}, each taken as exactly one: SQL's null propagates through the call. A list stays
     *  as it is: it holds many. */
    private List<TypedSpec> eachOne(RelationalOperation.FunctionCall call) {
        List<TypedSpec> args = new ArrayList<>(call.args().size());
        for (RelationalOperation arg : call.args()) {
            TypedSpec value = translate(arg);
            args.add(isList(arg) ? value : b.one(value));
        }
        return args;
    }

    /** Whether {@code op} is a list as written, alone or at the end of a chain. */
    private static boolean isList(RelationalOperation op) {
        return switch (op) {
            case RelationalOperation.ArrayLiteral ignored -> true;
            case RelationalOperation.Group g -> isList(g.inner());
            case RelationalOperation.FunctionCall call -> dyna(call) == DynaFn.GROUP && call.args().size() == 1
                    && isList(call.args().get(0));
            case RelationalOperation.JoinNavigation at -> at.terminal() != null && isList(at.terminal());
            default -> false;
        };
    }

    /** A Boolean a mapping's {@code and}, {@code or}, {@code case} or {@code if} asks: one that may be NULL stands there
     *  as it is, as SQL reads it. */
    private TypedSpec condition(RelationalOperation operand) {
        if (operand instanceof RelationalOperation.Group g) {
            return condition(g.inner());
        }
        TypedSpec read = translate(operand);
        // (a comparison is a Boolean already, and a join's readers split its condition by them)
        return operand instanceof RelationalOperation.Comparison || operand instanceof RelationalOperation.BooleanOp
                || operand instanceof RelationalOperation.IsNull || operand instanceof RelationalOperation.IsNotNull
                ? read : b.one(read);
    }

    /** {@code cast(v, @String)} — the SQL VARCHAR coercion emission. */
    private TypedSpec strCast(TypedSpec v) {
        return b.cast(v, "String");
    }

    /** The SQL type name in {@code extractFromSemiStructured}'s third
     *  argument, as the pure primitive it extracts to (the engine's own
     *  tests spell 'VARCHAR'/'INTEGER'/...). */
    static String pureTypeFor(String sqlType) {
        return switch (sqlType.toUpperCase(java.util.Locale.ROOT)) {
            // the engine's own list (dbExtension.pure,
            // processExtractFromSemiStructured: BOOLEAN, CHAR, VARCHAR,
            // STRING, INTEGER, DECIMAL, FLOAT, DATE, DATETIME, TIMESTAMP,
            // SEMISTRUCTURED). STRING and DATETIME were missing here and
            // DECIMAL answered "Float", contradicting our own column-kind
            // table, which spells Decimal/Numeric as Decimal (audit
            // 2026-09-15 P3-5).
            case "VARCHAR", "CHAR", "STRING" -> "String";
            case "INTEGER", "INT", "BIGINT", "SMALLINT", "TINYINT" -> "Integer";
            case "FLOAT", "DOUBLE", "REAL" -> "Float";
            case "DECIMAL", "NUMERIC" -> "Decimal";
            case "BOOLEAN", "BIT" -> "Boolean";
            case "DATE" -> "StrictDate";
            case "TIMESTAMP", "DATETIME" -> "DateTime";
            // SEMISTRUCTURED (a sub-document, not a scalar) has no scalar
            // pure type here: LOUD, never guessed (a gap of lite's, refused when a query needs the mapping or the view: the normalizer on
            // demand, 2026-12-16; a view's lift since 2026-12-19)
            default -> throw gap(
                    "Unsupported SQL type '" + sqlType
                            + "' in extractFromSemiStructured (the engine's scalar list is"
                            + " BOOLEAN, CHAR, VARCHAR, STRING, INTEGER, DECIMAL, FLOAT,"
                            + " DATE, DATETIME, TIMESTAMP; SEMISTRUCTURED is read as an array's"
                            + " element, 'SEMISTRUCTURED[]', only)");
        };
    }

    /**
     * A bare column reference to a table the join chain reaches through more
     * than one path is irreducibly ambiguous: the legacy DSL addresses by
     * table name, which cannot pick between two sub-rows of the same table.
     * Fail loudly with guidance rather than resolve to an arbitrary sub-row.
     */
    private static RuntimeException ambiguousTableRef(String table, String column) {
        // a gap of lite's, refused when a query needs the mapping or the view (the normalizer on demand, 2026-12-16;
        // a view's lift since 2026-12-19)
        return gap(
                "Ambiguous column reference '" + table + "." + column + "': the join "
              + "chain reaches table '" + table + "' through more than one path, so a "
              + "bare column reference cannot identify which sub-row is meant. Pin the "
              + "intended sub-row with a join-terminal column (e.g. @SomeJoin | "
              + table + "." + column + ").");
    }

    TypedSpec translate(RelationalOperation op) {
        return switch (op) {
            case RelationalOperation.ColumnRef ref -> {
                // scope registers canonical names (MappingNormalizer owns
                // the default-schema spelling rule)
                String refTable = MappingNormalizer.canonicalTable(ref.table());
                TypedSpec path = rowOf(refTable);
                if (path == null && pipeline.ambiguousTables().contains(refTable)) {
                    throw ambiguousTableRef(refTable, ref.column());
                }
                if (path == null) {
                    // an expression reading a table it never joins: legend-engine compiles such a mapping, and such
                    // a view's column, so it is a gap of lite's, refused when a query needs it (the normalizer on
                    // demand, 2026-12-16; a view's lift since 2026-12-19)
                    String reason = "ColumnRef references table '" + refTable
                          + "' not in scope; available=" + inReach();
                    throw gap(reason);
                }
                yield b.read(path, ref.column());
            }
            case RelationalOperation.TargetColumnRef tref -> {
                if (target == null) {
                    // a mapping's is refused. In a view's column legend-engine compiles it, so the lift has a
                    // gap: lite writes no {target} outside a join's condition (legend-pure refuses such a view,
                    // its edition's rule and lite's: ViewRecord.tableOfAnotherDatabase)
                    String reason = MappingReferences.targetOutsideJoin(tref.column());
                    throw pipeline.expandsMapping() ? MappingReferences.refused(reason) : gap(reason);
                }
                yield b.read(target, tref.column());
            }
            case RelationalOperation.Literal lit -> literalToValueSpec(b, lit.value());
            case RelationalOperation.FunctionCall call
                    when dyna(call) instanceof DynaFn hashed && DYNA_HASH_TYPES.containsKey(hashed) ->
                    // SQL-lane operand: optional column reads null-
                    // propagate; hash(String[1], ...) is strict — the
                    // 'position' toOne idiom
                    b.call("hash", b.one(translate(call.args().get(0))),
                            b.enumValue("meta::pure::functions::hash::HashType",
                                    java.util.Objects.requireNonNull(DYNA_HASH_TYPES.get(hashed))));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.DAY_OF_WEEK && call.args().size() == 1 ->
                    // the DYNA returns the day NAME (a string); pure's
                    // dayOfWeek returns the enum — toString is the name
                    b.call("toString", b.call("dayOfWeek", translateArgs(call)));
            // the DYNAs month and quarter are the NUMBERS, where Pure's of those names are enumerations; monthName is the
            // name, as dayOfWeek's is
            case RelationalOperation.FunctionCall call
                    when (dyna(call) == DynaFn.MONTH || dyna(call) == DynaFn.QUARTER) && call.args().size() == 1 ->
                    b.call(dyna(call) == DynaFn.MONTH ? "monthNumber" : "quarterNumber", eachOne(call));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.MONTH_NAME && call.args().size() == 1 ->
                    b.call("toString", b.call("month", eachOne(call)));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.DAY_OF_WEEK_NUMBER
                    && (call.args().size() == 1 || call.args().size() == 2) -> {
                    // Engine H2: 1-arg = DAY_OF_WEEK (SUNDAY=1); the 2-arg
                    // form fixes the week start — 'Monday' emits
                    // ISO_DAY_OF_WEEK, 'Sunday' emits DAY_OF_WEEK, anything
                    // else asserts (dayOfWeekNumberH2). The pure native
                    // lowers to isodow (Monday=1), so Sunday-based forms
                    // conform by emission: mod(isodow, 7) + 1.
                    String weekStart = "Sunday";
                    if (call.args().size() == 2) {
                        if (!(call.args().get(1) instanceof RelationalOperation.Literal lit)
                                || !(lit.value() instanceof String ws)
                                || !(ws.equalsIgnoreCase("Monday")
                                        || ws.equalsIgnoreCase("Sunday"))) {
                            throw new UnsupportedMappingException(
                                    "dayOfWeekNumber requires 'Sunday' or"
                                  + " 'Monday' as the week start (engine assert)");
                        }
                        weekStart = (String) lit.value();
                    }
                    // SQL-lane operand (the 'position' toOne idiom):
                    // dayOfWeekNumber's real signature is strict Date[1]
                    TypedSpec iso = b.call("dayOfWeekNumber", b.one(translate(call.args().get(0))));
                    yield weekStart.equalsIgnoreCase("Monday")
                            ? iso
                            : b.run("plus", b.call("mod", iso, b.whole(7L)), b.whole(1L));
            }
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.ADJUST && call.args().size() == 3
                    && call.args().get(2) instanceof RelationalOperation.Literal ul
                    && ul.value() instanceof String unit -> {
                    // the dyna spells the DurationUnit as a string literal;
                    // operands are SQL-lane (the 'position' toOne idiom)
                    yield b.call("adjust", b.one(translate(call.args().get(0))), b.one(translate(call.args().get(1))),
                            b.enumValue("meta::pure::functions::date::DurationUnit",
                                    unit.toUpperCase(java.util.Locale.ROOT)));
            }
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.CONVERT_TIME_ZONE && call.args().size() == 3 ->
                    b.exact(Pure.Lite.CONVERT_TIME_ZONE_FORMAT, translateArgs(call));
            // FORMAT dynafunctions: parseDate/convertDate/convertDateTime/
            // toTimestamp with a format string route to the lite natives
            // (strptime with translated tokens at lowering); convertDate
            // without a format is the ISO spelling; convertVarchar128 is
            // the VARCHAR coercion.
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.PARSE_DATE && call.args().size() == 2 ->
                    b.exact(Pure.Lite.PARSE_DATE_FORMAT, translateArgs(call));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.CONVERT_DATE && call.args().size() <= 2 -> {
                    List<TypedSpec> as = translateArgs(call);
                    yield b.exact(Pure.Lite.CONVERT_DATE_FORMAT, as.size() == 2 ? as
                                    : List.of(as.get(0), b.text("yyyy-MM-dd")));
            }
            case RelationalOperation.FunctionCall call
                    when (dyna(call) == DynaFn.CONVERT_DATE_TIME
                            || dyna(call) == DynaFn.TO_TIMESTAMP)
                    && call.args().size() == 2 ->
                    b.exact(Pure.Lite.CONVERT_DATE_TIME_FORMAT, translateArgs(call));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.CONVERT_VARCHAR128 && call.args().size() == 1 ->
                    strCast(translate(call.args().get(0)));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.SPLIT_PART && call.args().size() == 3 -> {
                    // the DYNAFUNCTION accepts a string-typed part index (the
                    // corpus maps VARCHAR columns); pure splitPart requires
                    // Integer — conform by EMISSION: cast(@Integer) is a
                    // no-op on integer columns, CAST AS BIGINT on text
                    TypedSpec a0 = translate(call.args().get(0));
                    TypedSpec a1 = translate(call.args().get(1));
                    TypedSpec a2 = translate(call.args().get(2));
                    // token/part are strict [1] in pure's signature; a
                    // column operand is SQL-lane null-propagating — the
                    // 'position' toOne idiom (a0 stays bare: pure's own
                    // first param is [0..1]).
                    // INDEX BASE: the dynafunction is SQL's split_part
                    // (every dialect extension spells it verbatim; parts
                    // count from 1), pure's splitPart counts from 0
                    // (splitPart.pure: 'Hello World'->splitPart(' ', 0) is
                    // 'Hello') — conform by emission, part - 1. (Empty
                    // tokens still differ: SQL keeps them, pure drops them.)
                    yield b.call("splitPart", a0, b.one(a1), b.run("minus", b.cast(b.one(a2), "Integer"), b.whole(1L)));
            }
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.CASE && call.args().size() >= 3
                            && call.args().size() % 2 == 1 -> {
                    // the relational 'case' dynafunction:
                    // case(c1, v1 [, c2, v2 ...], default) — pure spells it
                    // as nested if(cond, {|then}, {|else})
                    TypedSpec tail = value(
                            call.args().get(call.args().size() - 1));
                    for (int i = call.args().size() - 3; i >= 0; i -= 2) {
                        TypedSpec cond = condition(call.args().get(i));
                        TypedSpec then = value(call.args().get(i + 1));
                        tail = b.choice(cond, then, tail);
                    }
                    yield tail;
            }
            default -> translateTail(op);
        };
    }

    private static final String LAMBDA_PENDING =
            "a lambda over an array (array_reduce) is not supported by this platform yet";

    /** Arm group 2 of the relational-op dispatch (sequential order
     * preserved — the split is at an arm boundary). */
    private TypedSpec translateTail(RelationalOperation op) {
        return switch (op) {
            // coalesce([a, b]) is coalesce(a, b): a list holds no absent value, so it cannot be written as one
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.COALESCE && call.args().size() == 1
                    && call.args().get(0) instanceof RelationalOperation.ArrayLiteral list ->
                    translate(new RelationalOperation.FunctionCall(call.name(), list.elements()));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.CONCAT && call.args().size() >= 2 -> {
                    // The variadic 'concat' dynafunction has NO pure-function
                    // counterpart (engine renders it per-dialect straight to
                    // SQL); real pure spells string concatenation with plus.
                    // SQL concat COERCES its arguments — each wraps in
                    // cast(@String), whose lowering is the SQL VARCHAR cast
                    // (the DATABASE's own formatting: '2014-01-01 06:30:00',
                    // not pure toString's ISO form — audit), a no-op for
                    // strings.
                    // ONE run: string::plus(String[*]) — the engine's n-ary
                    // carrier, exactly what the parser spells for a + b + c
                    List<TypedSpec> parts = new ArrayList<>(call.args().size());
                    for (RelationalOperation part : call.args()) {
                        parts.add(b.one(strCast(translate(part))));
                    }
                    yield parts.size() == 1 ? parts.get(0)
                            : b.run("plus", parts);
            }
            case RelationalOperation.FunctionCall call
                    when new SemiStructuredArrays(b, this).value(call) instanceof TypedSpec read -> read;
            // extractFromSemiStructured(col, 'a.b[0]', 'SQLTYPE'): real pure's to(get(get(get(col, 'a'), 'b'), 0), @Type)
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.EXTRACT_FROM_SEMI_STRUCTURED
                    && call.args().size() == 3
                    && call.args().get(1) instanceof RelationalOperation.Literal written
                    && written.value() instanceof String path
                    && call.args().get(2) instanceof RelationalOperation.Literal lit
                    && lit.value() instanceof String sqlType -> {
                TypedSpec value = translate(call.args().get(0));
                yield b.to(SemiStructuredPath.read(b, value, path), pureTypeFor(sqlType));
            }
            // written any other way (two arguments, a path or a type that is no string): legend-engine compiles it, and
            // lite writes no Pure for it yet
            case RelationalOperation.FunctionCall call when dyna(call) == DynaFn.EXTRACT_FROM_SEMI_STRUCTURED ->
                    throw gap("extractFromSemiStructured is written here with other arguments than a value, a path"
                            + " and a type's name; that shape is not supported by this platform yet");
            // Dynafunction spellings with no same-named pure native:
            // isNull/isNotNull ARE isEmpty/isNotEmpty on [0..1] values;
            // group(x) is parenthesization; if's branches must be THUNKS
            // (real pure's if takes zero-param lambdas — the dynafunction
            // spelling passes plain expressions).
            // The 'indexOf' DYNAFUNCTION has SQL locate() semantics —
            // 1-BASED position, and since C1.5c the pure-relational
            // indexOf rule IS 1-based locate (engine parity), so the
            // dynafunction forwards VERBATIM (the old +1 emission paired
            // with the 0-based rule; both sides dropped together).
            // A3 of the compatibility program (PR1, 2026-11-19): SQL's meaning by name, lite's sqlPosition (the
            // database's STRPOS verbatim), so Pure's indexOf can take Pure's 0-based meaning
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.INDEX_OF && call.args().size() == 2 ->
                    b.exact(com.legend.builtin.Pure.Lite.SQL_POSITION, eachOne(call));
            // dyna 'substring' is SQL SUBSTRING (1-based start, LENGTH
            // third arg) and the RELATIONAL substring rule is now a
            // VERBATIM passthrough with the H2 sub-1-start clamp — args
            // forward unchanged (the old pure-semantics pre-shift paired
            // with the lowering's re-shift; both sides dropped together).
            // The operands are SQL-lane, as the generic dyna path's: every
            // one wraps in the 'position' toOne idiom, since pure's
            // substring is strict String[1] and a column reached through
            // a join reads [0..1] (the stress corpus's substring cells,
            // 2026-10-29).
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.SUBSTRING
                    && (call.args().size() == 2 || call.args().size() == 3) ->
                // A3 (PR1): SQL's SUBSTRING by name, lite's sqlSubstring (verbatim), so Pure's substring can take
                // Pure's meaning
                b.exact(com.legend.builtin.Pure.Lite.SQL_SUBSTRING, eachOne(call));
            // dyna 'add'/'sub' are SQL ARITHMETIC — pure spells them
            // plus/minus; the bare names would hit pure's COLLECTION
            // add(T[*],T[1]) and type [*]
            // The dyna lane is SQL: optional column reads flow into the
            // arithmetic and null-propagate. Pure's plus/minus are [1]
            // (the strict kernel now enforces real MultiplicityMatch), so
            // the translated operands wrap in toOne — the 'position'
            // idiom below, now uniform across the dyna emissions.
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.ADD && call.args().size() == 2 ->
                    b.run("plus", eachOne(call));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.SUB && call.args().size() == 2 ->
                    b.run("minus", eachOne(call));
            // SQL POSITION(needle, haystack) — 1-based, arguments REVERSED
            // vs pure's indexOf(haystack, needle); forwards verbatim like
            // the indexOf dynafunction above (C1.5c made the rule 1-based)
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.POSITION && call.args().size() == 2 ->
                    // toOne on the haystack: an OPTIONAL column read would
                    // otherwise infect the whole arithmetic chain with [*]
                    // (SQL null-propagates; erasure makes toOne free); A3 (PR1): SQL's position by name, lite's
                    // sqlPosition
                    b.exact(com.legend.builtin.Pure.Lite.SQL_POSITION, b.one(translate(call.args().get(1))),
                            translate(call.args().get(0)));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.IS_NULL && call.args().size() == 1 ->
                    b.call("isEmpty", translate(call.args().get(0)));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.IS_NOT_NULL && call.args().size() == 1 ->
                    b.call("isNotEmpty", translate(call.args().get(0)));
            case RelationalOperation.FunctionCall call when dyna(call) == DynaFn.NULL_SAFE_EQUAL ->
                    b.call("not", b.exact(com.legend.builtin.Pure.Lite.IS_DISTINCT_FROM, eachOne(call)));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.GROUP && call.args().size() == 1 ->
                    translate(call.args().get(0));
            case RelationalOperation.FunctionCall call
                    when dyna(call) == DynaFn.IF && call.args().size() == 3 ->
                    b.choice(condition(call.args().get(0)), 
                                    value(call.args().get(1)), 
                                    value(call.args().get(2)));
            case RelationalOperation.FunctionCall call
                    when (dyna(call) == DynaFn.OR || dyna(call) == DynaFn.AND)
                    && call.args().size() > 2 -> {
                // The or/and DYNAs are VARIADIC (corpus testMerge.pure:121
                // or(4 disjuncts)); real pure boolean::or/and are binary —
                // conform by emission: fold left into nested binary calls.
                TypedSpec acc = condition(call.args().get(0));
                for (int i = 1; i < call.args().size(); i++) {
                    acc = b.call(call.name(), acc, condition(call.args().get(i)));
                }
                yield acc;
            }
            // Wire-vocabulary passthrough — the DATA BOUNDARY: a name in
            // the engine's dynaFn vocabulary that types against a
            // lite-internal shim is respelled to its exact identity HERE
            // (wireEmissionName); real pure names pass through and
            // resolve in the user namespace. Operands are SQL-LANE:
            // optional column reads null-propagate, while most pure
            // counterparts are strict [1] (the kernel enforces real
            // MultiplicityMatch since audit slice 2) — every arg wraps
            // in the 'position' toOne idiom (typing-level trust; the
            // lowering's erasure keeps SQL identical, and [1] args are
            // unaffected).
            case RelationalOperation.FunctionCall call -> {
                // named before its arguments are read: an unsupported dynafunction is refused first
                String name = dynaFnName(call);
                yield functionCall(call, name,
                        eachOne(call));
            }
            case RelationalOperation.Comparison cmp -> {
                // a RELATIONAL comparison over a column has SQL null
                // semantics BY DEFINITION — conform by EMISSION (toOne;
                // erasure at lowering) so the [1] overload applies and no
                // [0..1] guard conjunct spells (engine mapping-~filter /
                // view-filter SQL is bare; the guards belong to USER pure
                // filters only).
                TypedSpec left = translate(cmp.left());
                TypedSpec right = translate(cmp.right());
                yield b.call(comparisonFn(cmp.op()), isScalar(cmp.left()) ? b.one(left) : left,
                        isScalar(cmp.right()) ? b.one(right) : right);
            }
            case RelationalOperation.BooleanOp bo -> b.call(bo.op() == LogicalOp.AND ? "and" : "or",
                    condition(bo.left()), condition(bo.right()));
            // Relational 'is (not) null' translates to REAL pure's
            // isEmpty/isNotEmpty — identical semantics on [0..1] values
            // (the lite isNull/isNotNull natives are gone).
            case RelationalOperation.IsNull n -> b.call("isEmpty", translate(n.operand()));
            case RelationalOperation.IsNotNull n -> b.call("isNotEmpty", translate(n.operand()));
            case RelationalOperation.Group g ->
                    translate(g.inner());
            // each element a store's value, so one value, as every other operand of a store's function is
            case RelationalOperation.ArrayLiteral arr -> {
                List<TypedSpec> values = new ArrayList<>(arr.elements().size());
                for (RelationalOperation element : arr.elements()) {
                    TypedSpec value = translate(element);
                    values.add(element instanceof RelationalOperation.Literal ? value : b.one(value));
                }
                yield b.many(values);
            }
            case RelationalOperation.JoinNavigation jn -> joinNavigation(jn);
            case RelationalOperation.LambdaParam parameter
                    when tables.get(SemiStructuredArrays.PARAMETER + parameter.name())
                            instanceof TypedSpec element -> element;
            // a lambda of a function lite does not write (array_reduce)
            case RelationalOperation.Lambda ignored -> throw gap(LAMBDA_PENDING);
            case RelationalOperation.LambdaParam ignored -> throw gap(LAMBDA_PENDING);
            // group-1 types never reach here (their arms matched above);
            // javac still needs coverage over the sealed hierarchy
            default -> throw new IllegalStateException(
                    "relational-op dispatch: unexpected " + op.getClass());
        };
    }

    /** A hoisted join chain: the pipeline carries it as a join(~alias, ...)
     * step whose sub-row is $row.&lt;alias&gt;; the terminal reads from that
     * sub-row's table scope (a navigation with no terminal is a gap). */
    private TypedSpec joinNavigation(RelationalOperation.JoinNavigation jn) {
        if (row == null || !pipeline.hasSlots()) {
            // a gap of lite's, refused when a query needs the mapping or the view (the normalizer on demand,
            // 2026-12-16; a view's lift since 2026-12-19)
            throw gap(
                    "Nested JoinNavigation in scope without pipeline; "
                  + "JoinNav inside association predicates or join "
                  + "conditions is not supported.");
        }
        if (jn.terminal() == null) {
            // a navigation that reads no column at its end, written as a value (a view's column `x: @J`, a function's
            // argument, a filter's or a group-by key's, in a view or a mapping): its value would be the joined row
            // itself, which nothing reads, for a query reads a joined row's columns (Pipelines.rewriteRowReads; until
            // 2026-12-21 the row was returned here and the first query failed inside lite: the third audit of PR
            // #386, S2). A shape lite cannot write yet, so a gap, as every such shape is (legend-engine compiles such
            // a view's column: view-rules.tsv, g29), refused when a query needs the view or the mapping
            throw gap("a join navigation that reads no column at its end (" + chainText(jn.chain())
                    + ") is not supported by this platform yet as a value");
        }
        Hoisted at = pipeline.hoisted(jn.databaseName(), jn.chain());
        // ENGINE (pureToSQLQuery.pure resolveJoinElement): the terminal's
        // columns are re-resolved in the JOINED cursor — reprocessAliases
        // (OldAliasToNewAlias(tac.alias -> op.alias)) for a plain column,
        // the extracted columns for a DynaFunction. The spelled table is
        // grammar: `| firmTable.ADDRESSID` after a chain ending on
        // personTable reads personTable's ADDRESSID (golden:
        // "persontable_0".ADDRESSID exported from the isolated subselect).
        // Resolving it by its spelled name read the ROOT row and dropped
        // the chain's fan-out (testIsolatioWhereNoConstaintsAndInnerJoin).
        // A column the chain end does NOT declare stays where it is
        // spelled (TestMappingWithViewJoins: `| firmTable.LEGALNAME` after
        // a hop onto a view without LEGALNAME reads the root — the
        // engine's extracted-column projection finds it there). Batch 62.
        RelationalOperation terminal = rebaseToTable(jn.terminal(), at.table(),
                c -> !c.table().equals(at.table()) && java.util.Objects.requireNonNull(at.end(),
                        "the end of a chain another table's column is read at").has(c.column()));
        return with(at.table(), b.read(row, at.slot())).translate(terminal);
    }

    /** A join chain as written: {@code @J1 > @J2}. */
    private static String chainText(List<JoinChainElement> chain) {
        StringBuilder out = new StringBuilder();
        for (JoinChainElement hop : chain) {
            out.append(out.isEmpty() ? "@" : " > @").append(hop.joinName());
        }
        return out.toString();
    }

    /** Every column reference inside a join chain's terminal re-aliased to
     * the chain-end table (the engine's reprocessAliases); nested join
     * navigations keep their own chains. */
    private static RelationalOperation rebaseToTable(RelationalOperation t,
            String table,
            java.util.function.Predicate<RelationalOperation.ColumnRef> moves) {
        return switch (t) {
            case RelationalOperation.ColumnRef cr -> moves.test(cr)
                    ? new RelationalOperation.ColumnRef(cr.databaseName(), table,
                            cr.column())
                    : cr;
            case RelationalOperation.JoinNavigation nested -> nested;
            default -> t.mapChildren(x -> rebaseToTable(x, table, moves));
        };
    }

    static TypedSpec literalToValueSpec(BodyBuilder b, Object value) {
        if (value instanceof String s)  return b.text(s);
        if (value instanceof Long l)    return b.whole(l);
        if (value instanceof Integer i) return b.whole((long) i);
        if (value instanceof Double d)  return b.real(d);
        if (value instanceof Boolean t) return b.truth(t);
        // a gap of lite's, refused when a query needs the mapping or the view (the normalizer on demand, 2026-12-16;
        // a view's lift since 2026-12-19)
        throw gap("Unsupported literal type: "
                + (value == null ? "null" : value.getClass().getName()));
    }

    static String comparisonFn(ComparisonOp op) {
        // ORDERING ops route the Any-typed Lite shims: the engine never
        // type-checks DynaFunc condition operands (untyped Literal), so
        // a Date column vs a quoted string literal must not die in
        // pure's same-family overload table (ledger cluster 18);
        // EQ and NEQ take Any already.
        return switch (op) {
            case EQ  -> "equal";
            // the store's own: an absent side matches nothing, where Pure's not(equal(...)) is true
            case NEQ -> com.legend.builtin.Pure.Lite.NOT_EQUAL_ANSI;
            case LT  -> com.legend.builtin.Pure.Lite.LESS_THAN_ANY;
            case LTE -> com.legend.builtin.Pure.Lite.LESS_THAN_EQUAL_ANY;
            case GT  -> com.legend.builtin.Pure.Lite.GREATER_THAN_ANY;
            case GTE -> com.legend.builtin.Pure.Lite.GREATER_THAN_EQUAL_ANY;
        };
    }

    /** The pure spelling of an engine dynafunction the arms above did not
     *  rewrite — THE ONE lookup (DynaFn): a PURE operator passes through under
     *  its own name (the catalog's overloads decide), a SHIM takes its Lite
     *  identity, an UNSUPPORTED one fails loud naming the operator; a name the
     *  engine registers as no dynafunction is a plain pure function the
     *  expression calls, under its own name (no respelling: the 2026-09-11
     *  audit deleted the bare-name respelling table). */
    static String dynaFnName(RelationalOperation.FunctionCall call) {
        DynaFn d = dyna(call);
        if (d == null) {
            return call.name();
        }
        return switch (d.resolution()) {
            case PURE -> call.name();
            case SHIM -> d.liteFqn();
            case TRANSLATED -> throw new IllegalStateException("dynafunction '" + call.name()
                    + "' is declared TRANSLATED but no translator arm rewrote it");
            case UNSUPPORTED -> throw new com.legend.error.UnsupportedMappingException(
                    CatalogFeature.DYNAFUNCTION, "engine dynafunction '" + call.name() + "' is not supported by this platform yet (DynaFn."
                    + d.name() + "; the engine's dialects that register it: docs/engine-dynafunctions.tsv)");
        };
    }

    /** The declarations a dynafunction's PURE spelling names — the registry
     *  member's FQNs (DynaFnDecisions: the engine surface's); a name the engine registers as
     *  no dynafunction, or one respelled to a Lite FQN, carries none: the
     *  call resolves like any other. */
    private static List<String> dynaFnCandidates(RelationalOperation.FunctionCall call) {
        DynaFn d = dyna(call);
        return d != null && d.resolution() == DynaFn.Resolution.PURE ? d.fqns() : List.of();
    }

    /** A database function's call. One the registry gives no declarations (no dynafunction of the engine's, or one
     *  that passes through bare) is a Pure function the text names: its section's names decide it. */
    private TypedSpec functionCall(RelationalOperation.FunctionCall call, String name, List<TypedSpec> args) {
        DynaFn d = dyna(call);
        List<String> candidates = dynaFnCandidates(call);
        if (candidates.isEmpty() && (d == null || d.resolution() == DynaFn.Resolution.PURE)) {
            com.legend.compiler.NameResolver.CallNames named = pipeline.names().call(name, args.size());
            return b.among(named.function(), named.referents(), args);
        }
        return operatorCall(name, candidates, args);
    }

    /** The engine's arithmetic dynaFn IS the infix operator: its call is
     *  spelled exactly as the parser spells {@code a + b}, the arguments ITS one collection. A PURE dynafunction
     *  rides with the declarations its registry row names, the shape the
     *  resolver leaves on an import-resolved call. */
    private TypedSpec operatorCall(String fn, List<String> candidates, List<TypedSpec> args) {
        return args.size() >= 2 && Pure.isVariadicRun(candidates) ? b.runAmong(fn, candidates, args)
                : b.among(fn, candidates, args);
    }
}
