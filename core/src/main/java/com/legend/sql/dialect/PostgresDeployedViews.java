// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.DialectCapability;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlFn;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * {@link DeployedViews} on Postgres. Making either is undone with its transaction, and each is put in place of the one
 * before it with its rights kept ({@code CREATE OR REPLACE}), which Postgres itself refuses of a view whose columns do more
 * than grow, and of a function whose columns change at all. So a function answers the rows of a type of its own name, which
 * takes a new last column where it is. A new function is one that everybody may call unless its owner's defaults say
 * otherwise: where they do not, none is made.
 */
final class PostgresDeployedViews extends DeployedViews {

    /** The views, the functions and the types of the database, a view's row among none of them: each one's schema, name, comment
     *  and kind, the relation of its columns, which of a function is the type it returns, and a function's own number and its
     *  parameters' names. */
    private static final String HELD = "(SELECT n.nspname AS s, c.relname AS n, obj_description(c.oid, 'pg_class') AS c,"
            + " 'view' AS k, c.oid AS answers, NULL::oid AS f, NULL::text[] AS takes FROM pg_class c JOIN pg_namespace n ON n.oid"
            + " = c.relnamespace WHERE c.relkind = 'v' UNION ALL SELECT n.nspname, p.proname, obj_description(p.oid, 'pg_proc'),"
            + " 'function', p.prorettype, p.oid, p.proargnames FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace"
            + " UNION ALL SELECT n.nspname, t.typname, obj_description(t.oid, 'pg_type'), 'type', t.typrelid, NULL, NULL FROM"
            + " pg_type t JOIN pg_namespace n ON n.oid = t.typnamespace WHERE t.typcategory <> 'A' AND NOT EXISTS (SELECT FROM"
            + " pg_class v WHERE v.oid = t.typrelid AND v.relkind = 'v'))";

    private static final String MARKED = "'\\(access point ([^ ]+), deployed by legend-lite\\)$'";

    /** What begins and ends a text Postgres runs as one block. */
    private static final String BLOCK = "$lite$";

    PostgresDeployedViews(Postgres dialect) {
        super(dialect);
    }

    @Override
    public boolean ownersRights() {
        return true;
    }

    /** {@inheritDoc} A view that is not there, in a schema or without; a function, and its schema; a column of either; then a
     *  right. */
    @Override
    List<Refusal> refusals(com.legend.sql.SqlSource.Deployed read) {
        return List.of(new Refusal(RaiseKind.PRODUCT_NOT_DEPLOYED, read.arguments().isEmpty() ? List.of("42P01", "42703")
                : List.of("42883", "3F000", "42703")), new Refusal(RaiseKind.PRODUCT_NOT_ALLOWED, List.of("42501")));
    }

    @Override
    public String held(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    @Override
    public List<RenderedStatement> asked(List<Made> made) {
        List<Made> functions = made.stream().filter(m -> m.parameters() != null).toList();
        List<String> rows = new ArrayList<>();
        for (int i = 0; i < made.size(); i++) {
            Made m = made.get(i);
            rows.add(row(i, m, false));
            if (m.parameters() != null) {
                rows.add(row(i, m, true));
            }
        }
        List<RenderedStatement> asked = new ArrayList<>();
        asked.add(raising(() -> refused(its(made), "SELECT * FROM (SELECT m.which, CASE WHEN right(coalesce(o.c, ''), length(m.mark)) <>"
                + " m.mark THEN " + Wrong.TAKEN.place + " WHEN o.k <> m.kind THEN " + Wrong.KIND.place + " WHEN o.k = 'function' AND"
                + " o.answers IS DISTINCT FROM to_regtype(m.returns)::oid THEN " + Wrong.FORM.place + " WHEN o.f IS DISTINCT FROM"
                + " m.called::oid OR o.takes IS DISTINCT FROM m.takes THEN " + Wrong.PARAMETERS.place + " WHEN o.k <> 'function'"
                + " THEN (SELECT min(CASE WHEN w.i IS NULL THEN cardinality(m.columns) + 1 WHEN a.atttypid <> m.types[w.i] THEN w.i"
                + " END) FROM pg_attribute AS a LEFT JOIN unnest(m.columns) WITH ORDINALITY AS w(n, i) ON w.n = a.attname WHERE"
                + " a.attrelid = o.answers AND a.attnum > 0 AND NOT a.attisdropped) END AS place FROM " + HELD + " AS o JOIN (VALUES "
                + String.join(", ", rows) + ") AS m(which, s, n, kind, mark, returns, called, takes, columns, types) ON o.s = m.s AND"
                + " o.n = m.n AND (m.kind = 'view' OR (m.kind = 'type') = (o.k = 'type'))) AS w WHERE place IS NOT NULL",
                Wrong.values())));
        if (!functions.isEmpty()) {
            asked.add(raising(() -> "SELECT CASE WHEN EXISTS (SELECT FROM (SELECT coalesce((SELECT d.defaclacl FROM pg_default_acl"
                    + " d WHERE d.defaclrole = r.oid AND d.defaclnamespace = 0 AND d.defaclobjtype = 'f'), acldefault('f', r.oid))"
                    + " AS given FROM pg_roles r WHERE r.rolname = current_user UNION ALL SELECT d.defaclacl FROM pg_default_acl d"
                    + " JOIN pg_roles r ON r.oid = d.defaclrole JOIN pg_namespace n ON n.oid = d.defaclnamespace WHERE r.rolname ="
                    + " current_user AND d.defaclobjtype = 'f' AND n.nspname IN (" + listed(functions.stream().map(m ->
                            held(m.schema()))) + ")) AS d CROSS JOIN LATERAL aclexplode(d.given) AS a WHERE a.grantee = 0) THEN "
                    + raise(RaiseKind.FUNCTIONS_ARE_EVERYBODYS, functions.stream().map(Made::path).collect(Collectors.joining(
                            ", "))) + " ELSE NULL END"));
        }
        return asked;
    }

    /** The row of what {@code m} makes, or of {@code itsType}, that of a function's rows: a type has the types that lite gives
     *  its columns, and a view those of what it reads. */
    private String row(int which, Made m, boolean itsType) {
        List<SqlDdl.Parameter> parameters = itsType ? null : m.parameters();
        return "(" + which + ", " + literal(held(m.schema())) + ", " + literal(held(m.name())) + ", " + literal(itsType ? "type" : m.kind()) + ", "
                + literal(mark(m.path())) + ", " + (parameters == null ? "NULL" : literal(named(m))) + ", " + (parameters == null
                        ? "NULL" : "to_regprocedure(" + literal(called(m)) + ")") + "::regprocedure, " + (parameters == null ? "NULL"
                                : names(parameters.stream().map(SqlDdl.Parameter::name))) + "::name[]::text[], " + names(m.text()
                                        .answers().stream()) + "::name[], " + (itsType ? types((SqlDdl.CreateFunction) m.text())
                                                : "NULL") + "::regtype[]::oid[])";
    }

    /** The types of the columns of {@code function}, as a list of texts. */
    private String types(SqlDdl.CreateFunction function) {
        return "ARRAY[" + function.returns().stream().map(c -> literal(dialect.argumentType(c.type()))).collect(Collectors
                .joining(", ")) + "]";
    }

    private String names(Stream<String> names) {
        return "ARRAY[" + names.map(n -> literal(held(n))).collect(Collectors.joining(", ")) + "]";
    }

    /** {@inheritDoc} A function's name alone is enough here where one has it; its type goes last, since the function returns
     *  its rows, and one of an earlier form has none. */
    @Override
    String dropped(Made made, @Nullable String called) {
        return "DROP FUNCTION " + (called == null ? named(made) : called) + "; DROP TYPE IF EXISTS " + named(made);
    }

    @Override
    public List<RenderedStatement> making(Made made) {
        return switch (made.text()) {
            case SqlDdl.CreateView view -> List.of(making(view, made), sent("COMMENT ON VIEW " + named(made) + " IS "
                    + literal(view.comment())));
            case SqlDdl.CreateFunction function -> List.of(making(function, made), sent("COMMENT ON TYPE " + named(made) + " IS "
                    + literal("The columns of " + heldName(made) + " " + mark(made.path()))), sent("COMMENT ON FUNCTION "
                            + called(made) + " IS " + literal(function.comment())));
        };
    }

    /** {@inheritDoc} A view that asks who reads it lets no reader's own function or filter see the rows it hides. Which column
     *  Postgres did not take it for, it says by its first name alone: the view is made once more by a name of its own, and the
     *  two compared; the refusal undoes both. */
    private RenderedStatement making(SqlDdl.CreateView view, Made made) {
        AnsiSqlRenderer.KeptText body = dialect.keptText(view.body(), List.of(), view.raises());
        String other = dialect.keptName(view.schema(), "legend_lite as it would be");
        return raising(() -> block("", ordered(made) + "EXECUTE " + literal("CREATE OR REPLACE VIEW " + named(made) + " (")
                + " || its || " + literal(")" + (body.asksItsReader() ? " WITH (security_barrier)" : "") + " AS ") + " || "
                + inTheirOrder(body) + "; EXCEPTION WHEN invalid_table_definition THEN CREATE VIEW " + other + " " + dialect
                        .keptNames(view.columns()) + " AS " + body.sql() + "; PERFORM " + refusal(its(List.of(made)).getFirst(),
                                "(SELECT min(w.attnum) FROM pg_attribute a JOIN pg_attribute w ON w.attrelid = " + literal(other)
                                        + "::regclass AND w.attname = a.attname WHERE a.attrelid = " + literal(named(made))
                                        + "::regclass AND a.attnum > 0 AND (a.atttypid, a.atttypmod, a.attcollation) IS DISTINCT"
                                        + " FROM (w.atttypid, w.atttypmod, w.attcollation))") + "; RAISE; "));
    }

    /** The function, its type made or given what it lacks before it. Its body is read once, as it is made, so its tables are
     *  those found then; it runs with its owner's rights, as a view does, so that a reader needs none on the tables behind
     *  it. */
    private RenderedStatement making(SqlDdl.CreateFunction function, Made made) {
        AnsiSqlRenderer.KeptText body = dialect.keptText(function.body(), function.parameters(), function.raises());
        // a STABLE one's answer may be read again for the same arguments in a statement; one that draws has another each time
        String drawn = StatementForms.of(function.body()).functions().stream().anyMatch(SqlFn::drawsAfresh) ? "VOLATILE" : "STABLE";
        String type = named(made);
        return sent(block(" more text;", "IF to_regtype(" + literal(type) + ") IS NULL THEN CREATE TYPE " + type + " AS ("
                + function.returns().stream().map(c -> dialect.storedName(c.name(), false) + " " + dialect.argumentType(c.type()))
                        .collect(Collectors.joining(", ")) + "); END IF; SELECT string_agg('ADD ATTRIBUTE ' || quote_ident(c.n) ||"
                + " ' ' || c.t, ', ' ORDER BY c.i) INTO more FROM unnest(" + names(function.answers().stream()) + ", "
                + types(function) + ") WITH ORDINALITY AS c(n, t, i) WHERE NOT EXISTS (SELECT FROM " + there(made)
                + "); IF more IS NOT NULL THEN EXECUTE " + literal("ALTER TYPE " + type + " ") + " || more; END IF; "
                + ordered(made) + "EXECUTE " + literal("CREATE OR REPLACE FUNCTION " + named(made) + "(" + function.parameters()
                        .stream().map(p -> ((Postgres) dialect).headed(p.name()) + " " + dialect.argumentType(p.type())).collect(
                                Collectors.joining(", ")) + ") RETURNS SETOF " + type + " LANGUAGE sql " + drawn
                        + " SECURITY DEFINER BEGIN ATOMIC ") + " || " + inTheirOrder(body) + " || '; END'; "));
    }

    /** The columns of what there is of {@code made}, one of the name {@code c.n}. */
    private String there(Made made) {
        return "pg_attribute AS a WHERE a.attrelid = to_regclass(" + literal(named(made)) + ") AND a.attnum > 0 AND NOT"
                + " a.attisdropped AND a.attname = c.n";
    }

    /** Holds in {@code own} the columns of {@code made} in the model's order, and in {@code its} each in the place it has there,
     *  the new ones last. */
    private String ordered(Made made) {
        return "SELECT string_agg(quote_ident(c.n), ', ' ORDER BY c.at, c.i), string_agg(quote_ident(c.n), ', ' ORDER BY c.i) INTO"
                + " its, own FROM (SELECT *, (SELECT a.attnum FROM " + there(made) + ") AS at FROM unnest(" + names(made.text()
                        .answers().stream()) + ") WITH ORDINALITY AS c(n, i)) AS c; ";
    }

    /** The text of the query {@code body}, its columns in the order of {@code its} where that is not its own. */
    private String inTheirOrder(AnsiSqlRenderer.KeptText body) {
        return "CASE WHEN its = own THEN '' ELSE 'SELECT ' || its || ' FROM (' END || " + literal(body.sql()) + " || CASE WHEN its ="
                + " own THEN '' ELSE ') AS legend_lite (' || own || ')' END";
    }

    /** {@code statements} as one, which keeps two lists of columns and what {@code more} declares. */
    private static String block(String more, String statements) {
        if (statements.contains(BLOCK)) {
            throw new DialectCapability("a view's text holds " + BLOCK + ", which ends the"
                    + " block Postgres makes it in");
        }
        return "DO " + BLOCK + " DECLARE its text; own text;" + more + " BEGIN " + statements + "END " + BLOCK;
    }

    @Override
    public String answer(List<Made> made, List<Unmade> unmade, List<Behind> behind, List<String> schemas,
            List<SqlDdl.CreateTable> tables) {
        List<String> rows = known(made, unmade, behind, c -> c);
        String path = "substring(o.c from " + MARKED + ")";
        // a function's type goes with it
        rows.add(row(rows.size(), path, "o.s || '.' || o.n", "'left over ' || o.k", c -> c) + " FROM " + HELD
                + " AS o WHERE o.s IN (" + listed(schemas.stream().map(this::held)) + ") AND o.c ~ " + MARKED + " AND " + path
                + " NOT IN (" + paths(made) + ") AND NOT EXISTS (SELECT FROM pg_proc p JOIN pg_type t ON t.oid = p.prorettype"
                + " WHERE o.k = 'type' AND t.typrelid = o.answers)");
        rows.add(row(rows.size(), "NULL", "n.nspname || '.' || c.relname", literal(STRAY), c -> c) + " FROM pg_class c JOIN"
                + " pg_namespace n ON n.oid = c.relnamespace WHERE c.relkind IN ('r', 'p') AND n.nspname IN (" + listed(
                        Stream.concat(schemas.stream().map(this::held), tables.stream().map(this::heldSchema)))
                + ") AND n.nspname || '.' || c.relname NOT IN (" + listed(tables.stream().map(this::heldName)) + ")");
        return "SELECT a." + ANSWER.get(0) + ", a." + ANSWER.get(1) + ", a." + ANSWER.get(2) + " FROM ("
                + String.join(" UNION ALL ", rows) + ") AS a ORDER BY a.ord, a." + ANSWER.get(1);
    }
}
