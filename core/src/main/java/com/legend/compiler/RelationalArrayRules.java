// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler;

import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.DatabaseDefinition;
import com.legend.model.RelationalDataType;
import com.legend.model.RelationalOperation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * THE RULES OF AN ARRAY OPERATION WRITTEN IN THE RELATIONAL LANGUAGE: a lambda over an array ({@code array_filter},
 * {@code array_transform}, {@code array_reduce}), a lambda's parameter ({@code $x}), and an
 * {@code extractFromSemiStructured} whose path has a {@code [*]} segment. They are legend-engine's, which checks
 * them wherever it reads a relational operation (a join, a filter, a view's column, a mapping's line:
 * {@code HelperRelationalBuilder.processRelationalOperationElement} at the pin, 4.145.0), in its sentences; legend-pure
 * has no such grammar (its parser refuses the lambda), so they hold on every edition.
 *
 * <p>The walk follows the engine's, step for step, so among these rules' own errors the first is the engine's
 * first: a function's arguments left to right; an array lambda's collection, then its element type, then its
 * parameters' number, then (a reduce) its starting value, then its body with its parameters in scope. What the
 * engine does not read, this does not either: an argument after an {@code array_filter}'s or an
 * {@code array_transform}'s lambda, and the values of a {@code [a, b]} list. Every answer here was read off the
 * real engine, 104 models through it and through this
 * ({@code docs/records/normalizer-on-demand-2026-12-16/probes/engine-compile-tests/array-rules.tsv};
 * {@code EngineArrayRulesTest} holds each).
 *
 * <p>A name the model does not have is not this rule's error. The reference checks beside each caller own it
 * ({@code ModelIntegrity.checkStoreRefs}, {@code MappingReferences.columnRefs}) and run over the whole operation
 * before this does, where the engine resolves a name as its one walk meets it: an operation that breaks a rule
 * here and names a missing column further on is refused for the column by lite and for the rule by the engine.
 */
public final class RelationalArrayRules {

    private static final String FILTER = "array_filter";
    private static final String TRANSFORM = "array_transform";
    private static final String REDUCE = "array_reduce";
    private static final String FLATTEN = "array_flatten";
    private static final String EXTRACT = "extractFromSemiStructured";
    private static final String WILDCARD = "[*]";
    private static final String ARRAY_SUFFIX = "[]";
    private static final String SEMISTRUCTURED = "SEMISTRUCTURED";
    private static final Pattern WILDCARD_SPLIT = Pattern.compile(Pattern.quote(WILDCARD));

    /** The names an array lambda's parameter can be typed by (the engine's {@code buildDataType}). */
    private static final Set<String> ELEMENT_TYPES = Set.of("INTEGER", "FLOAT", "DECIMAL", "BOOLEAN", "DATE",
            "DATETIME", "TIMESTAMP", "CHAR", "VARCHAR", "STRING", SEMISTRUCTURED);

    private final ModelBuilder model;

    private RelationalArrayRules(ModelBuilder model) {
        this.model = model;
    }

    /**
     * Refuses {@code operation} where it breaks a rule. {@code db} is the database a column written without one is
     * read in (a database's own operation: that database; a mapping's line: its set's main table's), null where
     * there is none.
     */
    public static void check(RelationalOperation operation, @com.legend.base.Nullable String db, ModelBuilder model) {
        new RelationalArrayRules(model).read(operation, Set.of(), db);
    }

    // ---- the walk (the engine's processRelationalOperationElement)

    private void read(RelationalOperation op, Set<String> scope, @com.legend.base.Nullable String db) {
        switch (op) {
            case RelationalOperation.ColumnRef ignored -> {
            }
            case RelationalOperation.TargetColumnRef ignored -> {
            }
            case RelationalOperation.Literal ignored -> {
            }
            // a list's values are literals to the engine, which reads none of them as an operation
            case RelationalOperation.ArrayLiteral ignored -> {
            }
            case RelationalOperation.LambdaParam p -> {
                if (!scope.contains(p.name())) {
                    throw refused(CompileKind.LAMBDA_PARAMETER_NOT_IN_SCOPE, p.name());
                }
            }
            case RelationalOperation.Lambda ignored -> throw refused(CompileKind.LAMBDA_OUT_OF_PLACE);
            case RelationalOperation.JoinNavigation nav -> {
                if (nav.terminal() != null) {
                    read(nav.terminal(), scope, nav.databaseName() != null && !nav.databaseName().isEmpty()
                            ? nav.databaseName() : db);
                }
            }
            case RelationalOperation.Group g -> read(g.inner(), scope, db);
            case RelationalOperation.Comparison c -> {
                read(c.left(), scope, db);
                read(c.right(), scope, db);
            }
            case RelationalOperation.BooleanOp b -> {
                read(b.left(), scope, db);
                read(b.right(), scope, db);
            }
            case RelationalOperation.IsNull n -> read(n.operand(), scope, db);
            case RelationalOperation.IsNotNull n -> read(n.operand(), scope, db);
            case RelationalOperation.FunctionCall call -> call(call, scope, db);
        }
    }

    private void call(RelationalOperation.FunctionCall call, Set<String> scope, @com.legend.base.Nullable String db) {
        String path = wildcardPath(call);
        if (path != null) {
            read(withoutWildcards(call, path), scope, db);
            return;
        }
        if (!arrayLambda(call)) {
            for (RelationalOperation arg : call.args()) {
                read(arg, scope, db);
            }
            return;
        }
        RelationalOperation.Lambda lambda = (RelationalOperation.Lambda) call.args().get(1);
        RelationalOperation collection = call.args().get(0);
        read(collection, scope, db);
        elementType(collection, false, db);
        boolean reduce = REDUCE.equals(call.name());
        int takes = reduce ? 2 : 1;
        if (lambda.parameters().size() != takes) {
            throw refused(CompileKind.ARRAY_LAMBDA_PARAMETERS, call.name(), Integer.toString(takes),
                    Integer.toString(lambda.parameters().size()));
        }
        if (reduce) {
            if (call.args().size() != 3) {
                throw refused(CompileKind.ARRAY_REDUCE_ARGUMENTS);
            }
            RelationalOperation start = call.args().get(2);
            read(start, scope, db);
            // a string or a whole number: the real engine refuses a decimal as it refuses a column (its test of the
            // value's class names the column type Double, not the number: CompileKind.ARRAY_REDUCE_STARTING_VALUE)
            if (!(start instanceof RelationalOperation.Literal l
                    && (l.value() instanceof String || l.value() instanceof Long || l.value() instanceof Integer))) {
                throw refused(CompileKind.ARRAY_REDUCE_STARTING_VALUE);
            }
        }
        Set<String> inside = new HashSet<>(scope);
        inside.addAll(lambda.parameters());
        read(lambda.body(), inside, db);
    }

    /** An array function called with a lambda: the engine's {@code isArrayLambdaFunction}, the name as written. */
    private static boolean arrayLambda(RelationalOperation.FunctionCall call) {
        return call.args().size() >= 2 && call.args().get(1) instanceof RelationalOperation.Lambda
                && (FILTER.equals(call.name()) || TRANSFORM.equals(call.name()) || REDUCE.equals(call.name()));
    }

    // ---- an array lambda's collection (the engine's resolveArrayElementType, on the operation as it compiled it)

    /** Refuses {@code written} as an array lambda's collection where the type of its elements cannot be told. */
    private void elementType(RelationalOperation written, boolean transformBody, @com.legend.base.Nullable String db) {
        RelationalOperation op = compiled(written);
        switch (op) {
            case RelationalOperation.FunctionCall call when arrayLambda(call) -> {
                // a filter yields what it was given, and its own collection was checked when it was read
                if (TRANSFORM.equals(call.name())) {
                    RelationalOperation body = compiled(((RelationalOperation.Lambda) call.args().get(1)).body());
                    if (!(body instanceof RelationalOperation.FunctionCall b && EXTRACT.equals(b.name()))) {
                        throw refused(CompileKind.ARRAY_LAMBDA_TRANSFORM_ELEMENT);
                    }
                    elementType(body, true, db);
                } else if (REDUCE.equals(call.name())) {
                    // a reduce yields one value
                    throw refused(CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN);
                }
            }
            case RelationalOperation.FunctionCall call when FLATTEN.equals(call.name()) && call.args().size() == 1 ->
                    elementType(call.args().get(0), transformBody, db);
            case RelationalOperation.FunctionCall call when EXTRACT.equals(call.name()) && call.args().size() == 3
                    && call.args().get(2) instanceof RelationalOperation.Literal l
                    && l.value() instanceof String declared -> {
                String type = declared.toUpperCase(Locale.ROOT);
                if (type.endsWith(ARRAY_SUFFIX)) {
                    holds(type.substring(0, type.length() - ARRAY_SUFFIX.length()));
                } else if (transformBody) {
                    // a transform's body names the type of each element it yields, SEMISTRUCTURED among them
                    holds(type);
                } else if (!SEMISTRUCTURED.equals(type)) {
                    // SEMISTRUCTURED says the shape is not known, and a document may be an array
                    throw refused(CompileKind.ARRAY_LAMBDA_NOT_A_COLLECTION, declared);
                }
            }
            case RelationalOperation.ColumnRef column -> semiStructured(column, db);
            // a join's {target} column has no table until a join is navigated: the engine names it '?'
            case RelationalOperation.TargetColumnRef ignored ->
                    throw refused(CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, "?");
            default -> throw refused(CompileKind.ARRAY_LAMBDA_ELEMENT_UNKNOWN);
        }
    }

    /** {@code written} as the engine holds it once read: a {@code [*]} extraction is its transforms. */
    private static RelationalOperation compiled(RelationalOperation written) {
        return written instanceof RelationalOperation.FunctionCall call ? withoutWildcards(call) : written;
    }

    /** {@code call} with a {@code [*]} path written as the transforms it means; any other call as it is. */
    public static RelationalOperation.FunctionCall withoutWildcards(RelationalOperation.FunctionCall call) {
        String path = wildcardPath(call);
        return path == null ? call : withoutWildcards(call, path);
    }

    private static void holds(String type) {
        if (!ELEMENT_TYPES.contains(type)) {
            throw refused(CompileKind.ARRAY_LAMBDA_ELEMENT_TYPE, type);
        }
    }

    /** A table's column declared SEMISTRUCTURED: a view's column never is, nor one declared JSON. A column with no
     *  database to read it in, or one its database does not have, is passed: the callers' reference checks refuse
     *  those (a mapping's {@code columnRefs} skips a column with no database too, which the set's expansion meets). */
    private void semiStructured(RelationalOperation.ColumnRef column, @com.legend.base.Nullable String db) {
        String in = column.databaseName() != null && !column.databaseName().isEmpty() ? column.databaseName() : db;
        if (in == null) {
            return;
        }
        DatabaseDefinition.ViewDefinition view =
                model.findView(in, KnowledgeLayer.canonicalTable(column.table())).orElse(null);
        if (view != null) {
            for (DatabaseDefinition.ViewDefinition.ViewColumnMapping declared : view.columnMappings()) {
                if (declared.name().equalsIgnoreCase(column.column())) {
                    throw refused(CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, declared.name());
                }
            }
            return;
        }
        DatabaseDefinition.ColumnDefinition declared =
                model.knowledge().column(in, column.table(), column.column()).orElse(null);
        if (declared != null && !(declared.dataType() instanceof RelationalDataType.SemiStructured)) {
            throw refused(CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED, declared.name());
        }
    }

    // ---- a [*] path (the engine's isWildcardExtraction and desugarWildcardExtraction)

    /** The path of an {@code extractFromSemiStructured(value, 'a[*].b', type)}, null for any other call. */
    private static @com.legend.base.Nullable String wildcardPath(RelationalOperation.FunctionCall call) {
        return EXTRACT.equals(call.name()) && call.args().size() == 3
                && call.args().get(1) instanceof RelationalOperation.Literal l && l.value() instanceof String path
                && path.contains(WILDCARD) ? path : null;
    }

    /**
     * {@code 'a.b[*].c[*].d'} as the engine rewrites it: an extraction of {@code a.b}, then one
     * {@code array_transform} a wildcard, each level but the last yielding documents and flattened, the last carrying
     * the type written; a path ending in {@code [*]} flattens its last level too.
     */
    private static RelationalOperation.FunctionCall withoutWildcards(RelationalOperation.FunctionCall call, String path) {
        if (!(call.args().get(2) instanceof RelationalOperation.Literal l && l.value() instanceof String declared)) {
            throw refused(CompileKind.WILDCARD_EXTRACTION_TYPE);
        }
        if (!declared.toUpperCase(Locale.ROOT).endsWith(ARRAY_SUFFIX)) {
            throw refused(CompileKind.WILDCARD_EXTRACTION_NOT_AN_ARRAY, declared);
        }
        String leaf = declared.substring(0, declared.length() - ARRAY_SUFFIX.length());
        List<String> parts = new ArrayList<>();
        for (String raw : WILDCARD_SPLIT.split(path, -1)) {
            parts.add(raw.startsWith(".") ? raw.substring(1) : raw);
        }
        boolean trailing = parts.get(parts.size() - 1).isEmpty();
        if (trailing) {
            parts.remove(parts.size() - 1);
        }
        if (parts.isEmpty() || parts.contains("")) {
            throw refused(CompileKind.WILDCARD_EXTRACTION_EMPTY_SEGMENT, path);
        }
        int last = parts.size() - 1;
        String documents = SEMISTRUCTURED + ARRAY_SUFFIX;
        RelationalOperation.FunctionCall current = extract(call.args().get(0), parts.get(0),
                last == 0 ? (trailing ? leaf + ARRAY_SUFFIX : leaf) : documents);
        for (int i = 1; i <= last; i++) {
            boolean isLast = i == last;
            String parameter = "wc" + i;
            RelationalOperation body = extract(new RelationalOperation.LambdaParam(parameter), parts.get(i),
                    isLast ? (trailing ? leaf + ARRAY_SUFFIX : leaf) : documents);
            current = new RelationalOperation.FunctionCall(TRANSFORM,
                    List.of(current, new RelationalOperation.Lambda(List.of(parameter), body)));
            if (!isLast || trailing) {
                current = new RelationalOperation.FunctionCall(FLATTEN, List.of(current));
            }
        }
        return current;
    }

    private static RelationalOperation.FunctionCall extract(RelationalOperation from, String path, String type) {
        return new RelationalOperation.FunctionCall(EXTRACT, List.of(from, RelationalOperation.Literal.string(path),
                RelationalOperation.Literal.string(type)));
    }

    private static ModelException refused(CompileKind kind, String... operands) {
        return new ModelException(LegendCompileException.Phase.MODEL, kind, List.of(operands));
    }
}
