// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.element.PureModelContext;
import com.legend.compiler.spec.edition.Edition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The refusal invariant (the normalizer on demand, {@code docs/designs/2026-12-16-normalizer-on-demand.md}, amended
 * 2026-12-18): a relational set is typed when a query first reads it, and what the typer refuses there is refused
 * where a query reads it. So, of one clean model and the same model with one thing broken, for every query:
 *
 * <ul>
 *   <li>a query that reads the broken thing is refused, in the typer's words;</li>
 *   <li>a query that does not read it plans <b>exactly the clean model's SQL</b>, or is refused in the same words
 *       (louder than it need be: each such case is named in {@link #LOUDER_THAN_NEEDED}).</li>
 * </ul>
 *
 * <p>There is no third outcome: SQL that differs from the clean model's is an answer computed without the broken
 * thing, the wrong answer the third audit of PR #336 found in a union (2026-12-18). The grid is every kind of class
 * mapping here, every break, every query; the order queries arrive in changes nothing.
 */
class RefusalInvariantTest {

    /** The model, its class mappings to come where the comment stands. */
    private static final String MODEL = """
            ###Pure
            Enum w::Kind { A, B }
            Enum w::Other { X, Y }
            Class w::Person { name: String[1]; age: Integer[0..1]; born: StrictDate[0..1]; kind: w::Kind[0..1];
              nicks: String[1..*];
              shout() { $this.name + '!' }: String[1];
              older() { $this.age->toOne() + 1 }: Integer[1];
              firmLegal() { $this.firm.legal }: String[0..1]; }
            Class w::Firm { legal: String[0..1]; id: Integer[0..1]; }
            Class w::Tgt { name: String[1]; age: Integer[0..1]; }
            Association w::PersonFirm { firm: w::Firm[0..1]; staff: w::Person[*]; }

            ###Relational
            Database w::DB
            (
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(200), AGE INTEGER, BORN DATE,
                BORN_TEXT VARCHAR(10), K VARCHAR(10), FIRM_ID INTEGER, FIRM_NAME VARCHAR(200))
              Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(200))
              Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)
              Join PersonFirmBroken(noSuchFn(PERSON.FIRM_ID) = FIRM.ID)
              Join PersonFirmUnsupported(chr(PERSON.FIRM_ID) = FIRM.LEGAL)
              Filter Adults(PERSON.AGE >= 18)
              Filter AdultsBroken(noSuchFn(PERSON.AGE) >= 18)
              Filter AdultsUnsupported(chr(PERSON.AGE) = 'x')
            )

            ###Mapping
            Mapping w::M
            (
              w::Kind: EnumerationMapping KM { A: 'a', B: 'b' }
              w::Other: EnumerationMapping OM { X: 'x', Y: 'y' }
              *w::Tgt: Pure
              {
                ~src w::Person
                name: $src.name,
                age: $src.age
              }
              // the class mappings
            )

            ###Mapping
            Mapping w::Outer ( include w::M )

            ###Connection
            RelationalDatabaseConnection w::Conn { store: w::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }

            ###Runtime
            Runtime w::RT { mappings: [w::M, w::Outer]; connections: [ w::DB: [ c0: w::Conn ] ]; }
            """;

    /** The slots a break fills, and what the clean model writes in each. */
    private static final Map<String, String> CLEAN = Map.of(
            "<FILTER>", "Adults",
            "<NICKS>", "",
            "<NAME>", "[w::DB] PERSON.NAME",
            "<BORN>", "[w::DB] PERSON.BORN",
            "<KIND>", "EnumerationMapping KM: [w::DB] PERSON.K",
            "<JOIN>", "@PersonFirm",
            "<LEGAL>", "[w::DB] FIRM.LEGAL",
            "<EMBEDDED_LEGAL>", "[w::DB] PERSON.FIRM_NAME");

    private static final String UNSUPPORTED = "'chr' is not supported by this platform yet";

    /** The typer's words for a property its set maps twice. */
    private static final String TWO_MAPPINGS = "has two mappings, and a property takes one";

    private static final String PERSON_LINES = """
                ~filter [w::DB] <FILTER>
                ~mainTable [w::DB] PERSON
                <NICKS>name: <NAME>,
                age: [w::DB] PERSON.AGE,
                born: <BORN>,
                kind: <KIND>,
                firm: [w::DB] <JOIN>
            """;

    private static final String CLEAN_PERSON_LINES = fill(PERSON_LINES, null, null);

    private static final String FIRM_LINES = """
                ~mainTable [w::DB] FIRM
                legal: <LEGAL>,
                id: [w::DB] FIRM.ID
            """;

    private static final String FIRM = "  *w::Firm: Relational\n  {\n" + FIRM_LINES + "  }\n";

    private static final String PERSON = "  *w::Person: Relational\n  {\n" + PERSON_LINES + "  }\n";

    private static final String UNION = "  *w::Person: Operation { meta::pure::router::operations::"
            + "union_OperationSetImplementation_1__SetImplementation_MANY_(p1, p2) }\n";

    /**
     * One kind of class mapping.
     *
     * @param name    the kind
     * @param sets    the mapping's class mappings, its slots unfilled
     * @param mapping the mapping a query reads from
     * @param reach   where this kind differs from the plain one in what a read reaches: a query's read, and the
     *                break's site it reaches (empty: none)
     */
    private record Shape(String name, String sets, String mapping, Map<String, String> reach) {
        Shape(String name, String sets) {
            this(name, sets, "w::M", Map.of());
        }

        Shape(String name, String sets, Map<String, String> reach) {
            this(name, sets, "w::M", reach);
        }

        /** A {@code ~distinct} set's rows are distinct over every column its lines read, so a line's break is in
         *  every query's SQL as the mapping writes it: there, the SQL is compared but for that list of columns. A
         *  count reads no column of the rows it counts, and a union lists each its members all have: there, the SQL
         *  is compared but for the members' lists. */
        String comparable(String sql) {
            if (sets.contains("~distinct")) {
                return sql.replaceAll("SELECT DISTINCT [^\\n]*", "SELECT DISTINCT ...");
            }
            return sql.startsWith("SELECT (SELECT COUNT(1)")
                    ? sql.replaceAll("SELECT (?!DISTINCT|\\().*? FROM ", "SELECT ... FROM ") : sql;
        }

        /** Whether the query reads what the break breaks. */
        boolean reads(Query query, Break broken) {
            for (String read : query.reads()) {
                if (reach.getOrDefault(read, PLAIN_REACH.getOrDefault(read, "")).equals(broken.site())) {
                    return true;
                }
            }
            return false;
        }
    }

    /** What a query's read reaches in the plain shape: the site a break may have broken. */
    private static final Map<String, String> PLAIN_REACH = Map.of(
            "person", "filter",
            "name", "name",
            "born", "born",
            "kind", "kind",
            "nicks", "nicks",
            "firm", "join",
            "firm>legal", "legal",
            "graph firm", "join",
            "graph firm>legal", "legal",
            "legal", "legal");

    private static final List<Shape> SHAPES = List.of(
            new Shape("plain", PERSON + FIRM),
            new Shape("included", PERSON + FIRM, "w::Outer", Map.of()),
            new Shape("distinct", PERSON.replace("    ~mainTable", "    ~distinct\n    ~mainTable") + FIRM),
            // a union of two sets over the one table: the break in one member, the other clean
            new Shape("union, second member", UNION
                    + "  w::Person[p1]: Relational\n  {\n" + CLEAN_PERSON_LINES + "  }\n"
                    + "  w::Person[p2]: Relational\n  {\n" + PERSON_LINES + "  }\n" + FIRM),
            new Shape("union, first member", UNION
                    + "  w::Person[p1]: Relational\n  {\n" + PERSON_LINES + "  }\n"
                    + "  w::Person[p2]: Relational\n  {\n" + CLEAN_PERSON_LINES + "  }\n" + FIRM),
            // the root set extends another: the break in the parent's lines, the child's own line clean
            new Shape("extends, break in the parent",
                    "  w::Person[p0]: Relational\n  {\n" + PERSON_LINES + "  }\n"
                    + "  *w::Person[p1] extends [p0]: Relational\n  {\n    age: [w::DB] PERSON.AGE\n  }\n" + FIRM),
            // the break in the child's own lines, which remap the parent's clean ones
            new Shape("extends, break in the child",
                    "  w::Person[p0]: Relational\n  {\n" + CLEAN_PERSON_LINES + "  }\n"
                    + "  *w::Person[p1] extends [p0]: Relational\n  {\n"
                    + "    <NICKS>name: <NAME>,\n    born: <BORN>,\n    kind: <KIND>,\n    firm: [w::DB] <JOIN>\n  }\n"
                    + FIRM),
            // the firm embedded in the person's own row: no join, and its legal the embedded line's
            new Shape("embedded",
                    PERSON.replace("firm: [w::DB] <JOIN>", "firm ( legal: <EMBEDDED_LEGAL> )") + FIRM,
                    Map.of("firm", "", "firm>legal", "embedded legal",
                            "graph firm", "", "graph firm>legal", "embedded legal")),
            // embedded, with a join for what the embedded mapping does not map: a projection reads the embedded
            // line, and a graph reads the firm through the join, its own set's lines (as before the amendment)
            new Shape("embedded, otherwise a join",
                    PERSON.replace("firm: [w::DB] <JOIN>",
                            "firm ( legal: <EMBEDDED_LEGAL> ) Otherwise ([w_Firm]: [w::DB] <JOIN>)") + FIRM,
                    Map.of("firm", "", "firm>legal", "embedded legal", "firm>id", "join")),
            // the association mapped by its own mapping, not by a line of the person's
            new Shape("association mapping",
                    PERSON.replace(",\n    firm: [w::DB] <JOIN>", "") + FIRM
                    + "  w::PersonFirm: Relational\n  {\n    AssociationMapping\n    (\n"
                    + "      firm[w_Person, w_Firm]: [w::DB] <JOIN>,\n"
                    + "      staff[w_Firm, w_Person]: [w::DB] @PersonFirm\n    )\n  }\n"),
            // the person's firm routed to a second set of the firm's: the break in the root set, which a query
            // through the person does not read
            new Shape("routed, break in the firm's root set",
                    PERSON.replace("firm: [w::DB] <JOIN>", "firm[f2]: [w::DB] <JOIN>") + FIRM
                    + "  w::Firm[f2]: Relational\n  {\n" + fill(FIRM_LINES, null, null) + "  }\n",
                    Map.of("firm>legal", "", "graph firm>legal", "")),
            // the break in the set routed to, which a query on the firms does not read
            new Shape("routed, break in the set routed to",
                    PERSON.replace("firm: [w::DB] <JOIN>", "firm[f2]: [w::DB] <JOIN>")
                    + fill(FIRM, null, null)
                    + "  w::Firm[f2]: Relational\n  {\n" + FIRM_LINES + "  }\n",
                    Map.of("legal", "")),
            // the firm a union of two sets, and the person's firm routed to each of them: the break in one member
            // (the fifth audit of PR #336: a member read through such a route was in no kind here)
            new Shape("routed to a union's members, break in a member",
                    PERSON.replace("firm: [w::DB] <JOIN>",
                            "firm[f2]: [w::DB] @PersonFirm,\n    firm[f1]: [w::DB] <JOIN>")
                    + "  *w::Firm: Operation { meta::pure::router::operations::"
                    + "union_OperationSetImplementation_1__SetImplementation_MANY_(f1, f2) }\n"
                    + "  w::Firm[f1]: Relational\n  {\n" + FIRM_LINES + "  }\n"
                    + "  w::Firm[f2]: Relational\n  {\n" + fill(FIRM_LINES, null, null) + "  }\n"));

    /**
     * One thing broken.
     *
     * @param name  the break
     * @param slot  the slot it fills
     * @param text  what it writes there
     * @param site  what it breaks, as {@link #PLAIN_REACH} names it
     * @param words the typer's words for it, any one of them
     */
    private record Break(String name, String slot, String text, String site, List<String> words) {
        Break(String name, String slot, String text, String site, String words) {
            this(name, slot, text, site, List.of(words));
        }

        /** What {@code slot} holds is a function lite does not support, which is no mistake: no compile fails on it. */
        static Break unsupported(String of, String slot, String text) {
            return new Break(of + ": a function lite does not support", slot, text, of.replace("the ", ""), UNSUPPORTED);
        }

        boolean fails() {
            return !words.contains(UNSUPPORTED);
        }

        boolean wordedAs(@com.legend.base.Nullable String refusal) {
            return refusal != null && words.stream().anyMatch(refusal::contains);
        }
    }

    private static final List<Break> BREAKS = List.of(
            new Break("name: a formula of the wrong type", "<NAME>", "plus([w::DB] PERSON.AGE, 1)",
                    "name", "expected String, got Integer"),
            new Break("name: an unknown function", "<NAME>", "noSuchFn([w::DB] PERSON.NAME)",
                    "name", "noSuchFn"),
            new Break("name: a column of another table", "<NAME>", "[w::DB] FIRM.LEGAL",
                    // in a ~distinct set the column is refused in the set's list of columns, before its line
                    "name", List.of("relation has no column 'LEGAL'", "unknown column 'LEGAL'")),
            new Break("born: a text column", "<BORN>", "[w::DB] PERSON.BORN_TEXT",
                    "born", "expected StrictDate, got String"),
            new Break("kind: another enumeration's mapping", "<KIND>", "EnumerationMapping OM: [w::DB] PERSON.K",
                    "kind", "expected w::Kind, got w::Other"),
            new Break("nicks: one column for one or more", "<NICKS>", "nicks: [w::DB] PERSON.NAME,\n    ",
                    "nicks", "declares multiplicity"),
            new Break("legal: a formula of the wrong type", "<LEGAL>", "plus([w::DB] FIRM.ID, 1)",
                    "legal", "expected String, got Integer"),
            new Break("legal: an unknown function", "<LEGAL>", "noSuchFn([w::DB] FIRM.LEGAL)",
                    "legal", "noSuchFn"),
            new Break("embedded legal: a formula of the wrong type", "<EMBEDDED_LEGAL>", "plus([w::DB] PERSON.AGE, 1)",
                    "embedded legal", "expected String, got Integer"),
            new Break("embedded legal: an unknown function", "<EMBEDDED_LEGAL>", "noSuchFn([w::DB] PERSON.FIRM_NAME)",
                    "embedded legal", "noSuchFn"),
            // two lines for a data type's property: the set's function binds the property twice, and the typer
            // refuses a property bound twice where a query reads it, whatever the property takes
            new Break("name: two lines", "<NAME>", "[w::DB] PERSON.NAME,\n    name: [w::DB] PERSON.NAME",
                    "name", TWO_MAPPINGS),
            new Break("nicks: two lines", "<NICKS>", "nicks: [w::DB] PERSON.NAME,\n    nicks: [w::DB] PERSON.NAME,\n    ",
                    "nicks", TWO_MAPPINGS),
            new Break("legal: two lines", "<LEGAL>", "[w::DB] FIRM.LEGAL,\n    legal: [w::DB] FIRM.LEGAL",
                    "legal", TWO_MAPPINGS),
            new Break("embedded legal: two lines", "<EMBEDDED_LEGAL>",
                    "[w::DB] PERSON.FIRM_NAME, legal: [w::DB] PERSON.FIRM_NAME",
                    "embedded legal", TWO_MAPPINGS),
            new Break("the join: an unknown function", "<JOIN>", "@PersonFirmBroken",
                    "join", "noSuchFn"),
            new Break("the filter: an unknown function", "<FILTER>", "AdultsBroken",
                    "filter", "noSuchFn"),
            Break.unsupported("name", "<NAME>", "chr([w::DB] PERSON.AGE)"),
            Break.unsupported("born", "<BORN>", "chr([w::DB] PERSON.AGE)"),
            Break.unsupported("kind", "<KIND>", "EnumerationMapping KM: chr([w::DB] PERSON.AGE)"),
            Break.unsupported("nicks", "<NICKS>", "nicks: chr([w::DB] PERSON.AGE),\n    "),
            Break.unsupported("legal", "<LEGAL>", "chr([w::DB] FIRM.ID)"),
            Break.unsupported("embedded legal", "<EMBEDDED_LEGAL>", "chr([w::DB] PERSON.AGE)"),
            Break.unsupported("the join", "<JOIN>", "@PersonFirmUnsupported"),
            Break.unsupported("the filter", "<FILTER>", "AdultsUnsupported"));

    /**
     * One query.
     *
     * @param name  the query
     * @param text  its text, {@code <M>} the mapping
     * @param reads what it reads, as {@link #PLAIN_REACH} names it: {@code person} where it reads the person's set
     *              at all, a property, {@code firm} for the navigation and {@code firm>legal} for a property read
     *              through it ({@code graph firm} and {@code graph firm>legal} in a graph)
     */
    private record Query(String name, String text, Set<String> reads) { }

    private static Query query(String name, String text, String... reads) {
        return new Query(name, "|" + text + "->from(<M>, w::RT)", Set.of(reads));
    }

    private static final String PEOPLE = "w::Person.all()";
    private static final String FIRMS = "w::Firm.all()";

    private static final List<Query> QUERIES = List.of(
            // one property, and several
            query("age", PEOPLE + "->project(~[age: p|$p.age])", "person", "age"),
            query("name", PEOPLE + "->project(~[name: p|$p.name])", "person", "name"),
            query("born", PEOPLE + "->project(~[born: p|$p.born])", "person", "born"),
            query("kind", PEOPLE + "->project(~[kind: p|$p.kind])", "person", "kind"),
            query("nicks", PEOPLE + "->project(~[nicks: p|$p.nicks])", "person", "nicks"),
            query("all four", PEOPLE + "->project(~[name: p|$p.name, age: p|$p.age, born: p|$p.born,"
                    + " kind: p|$p.kind])", "person", "name", "age", "born", "kind"),
            query("age, the old way", PEOPLE + "->project([p|$p.age], ['age'])", "person", "age"),
            query("name, the old way", PEOPLE + "->project([p|$p.name], ['name'])", "person", "name"),
            // through a derived property
            query("older", PEOPLE + "->project(~[o: p|$p.older()])", "person", "age"),
            query("shout", PEOPLE + "->project(~[s: p|$p.shout()])", "person", "name"),
            query("the firm's legal, derived", PEOPLE + "->project(~[l: p|$p.firmLegal()])",
                    "person", "firm", "firm>legal"),
            // in a filter, a sort, a group
            query("age where name", PEOPLE + "->filter(p|$p.name == 'x')->project(~[age: p|$p.age])",
                    "person", "name", "age"),
            query("born where age", PEOPLE + "->filter(p|$p.age > 1)->project(~[born: p|$p.born])",
                    "person", "age", "born"),
            query("age where kind", PEOPLE + "->filter(p|$p.kind == w::Kind.A)->project(~[age: p|$p.age])",
                    "person", "kind", "age"),
            query("age where shout", PEOPLE + "->filter(p|$p.shout() == 'x')->project(~[age: p|$p.age])",
                    "person", "name", "age"),
            query("age sorted by name", PEOPLE + "->sortBy(p|$p.name)->project(~[age: p|$p.age])",
                    "person", "name", "age"),
            query("name sorted by age", PEOPLE + "->sortBy(p|$p.age)->project(~[name: p|$p.name])",
                    "person", "name", "age"),
            query("ages by kind", PEOPLE + "->groupBy([p|$p.kind], [agg(p|$p.age, x|$x->sum())], ['k', 's'])",
                    "person", "kind", "age"),
            query("ages by name", PEOPLE + "->groupBy([p|$p.name], [agg(p|$p.age, x|$x->sum())], ['n', 's'])",
                    "person", "name", "age"),
            // through the navigation to the firm
            query("the firm's legal", PEOPLE + "->project(~[legal: p|$p.firm.legal])",
                    "person", "firm", "firm>legal"),
            query("the firm's id", PEOPLE + "->project(~[id: p|$p.firm.id])", "person", "firm", "firm>id"),
            query("age and the firm's legal", PEOPLE + "->project(~[age: p|$p.age, legal: p|$p.firm.legal])",
                    "person", "age", "firm", "firm>legal"),
            query("name and the firm's id", PEOPLE + "->project(~[name: p|$p.name, id: p|$p.firm.id])",
                    "person", "name", "firm", "firm>id"),
            query("age where the firm's legal", PEOPLE + "->filter(p|$p.firm.legal == 'x')"
                    + "->project(~[age: p|$p.age])", "person", "age", "firm", "firm>legal"),
            query("age where the firm's id", PEOPLE + "->filter(p|$p.firm.id == 1)->project(~[age: p|$p.age])",
                    "person", "age", "firm", "firm>id"),
            query("age where a firm of that legal exists", PEOPLE + "->filter(p|$p.firm->exists(f|$f.legal"
                    + " == 'x'))->project(~[age: p|$p.age])", "person", "age", "firm", "firm>legal"),
            query("age where a firm of that id exists", PEOPLE + "->filter(p|$p.firm->exists(f|$f.id == 1))"
                    + "->project(~[age: p|$p.age])", "person", "age", "firm", "firm>id"),
            query("age where there is a firm", PEOPLE + "->filter(p|$p.firm->isNotEmpty())"
                    + "->project(~[age: p|$p.age])", "person", "age", "firm"),
            // the firms, and back through the association
            query("firms' legal", FIRMS + "->project(~[legal: f|$f.legal])", "legal"),
            query("firms' id", FIRMS + "->project(~[id: f|$f.id])"),
            query("firms' id where legal", FIRMS + "->filter(f|$f.legal == 'x')->project(~[id: f|$f.id])", "legal"),
            query("firms' staff's names", FIRMS + "->project(~[n: f|$f.staff.name])", "person", "name"),
            query("firms' staff's ages", FIRMS + "->project(~[a: f|$f.staff.age])", "person", "age"),
            query("firms' id where staff of that name exist", FIRMS + "->filter(f|$f.staff->exists(p|$p.name"
                    + " == 'x'))->project(~[id: f|$f.id])", "person", "name"),
            query("firms' id where staff of that age exist", FIRMS + "->filter(f|$f.staff->exists(p|$p.age"
                    + " > 1))->project(~[id: f|$f.id])", "person", "age"),
            // a graph
            query("graph: age", PEOPLE + "->graphFetch(#{w::Person{age}}#)->serialize(#{w::Person{age}}#)",
                    "person", "age"),
            query("graph: name", PEOPLE + "->graphFetch(#{w::Person{name}}#)->serialize(#{w::Person{name}}#)",
                    "person", "name"),
            query("graph: age and the firm's id", PEOPLE + "->graphFetch(#{w::Person{age, firm{id}}}#)"
                    + "->serialize(#{w::Person{age, firm{id}}}#)", "person", "age", "graph firm"),
            query("graph: age and the firm's legal", PEOPLE + "->graphFetch(#{w::Person{age, firm{legal}}}#)"
                    + "->serialize(#{w::Person{age, firm{legal}}}#)", "person", "age", "graph firm",
                    "graph firm>legal"),
            query("graph: firms' legal", FIRMS + "->graphFetch(#{w::Firm{legal}}#)->serialize(#{w::Firm{legal}}#)",
                    "legal"),
            query("graph: firms' id", FIRMS + "->graphFetch(#{w::Firm{id}}#)->serialize(#{w::Firm{id}}#)"),
            // the values themselves, and a count
            query("the ages", PEOPLE + ".age", "person", "age"),
            query("the names", PEOPLE + ".name", "person", "name"),
            query("the firms' ids", PEOPLE + ".firm.id", "person", "firm", "firm>id"),
            query("the firms' legals", PEOPLE + ".firm.legal", "person", "firm", "firm>legal"),
            query("how many people", PEOPLE + "->size()", "person"),
            query("how many firms", FIRMS + "->size()"),
            // a class mapped from the person's, model to model
            query("the target's age", "w::Tgt.all()->project(~[age: t|$t.age])", "person", "age"),
            query("the target's name", "w::Tgt.all()->project(~[name: t|$t.name])", "person", "name"));

    private static final String SETS_GO_HERE = "  // the class mappings\n";

    private static String fill(String text, @com.legend.base.Nullable String slot,
            @com.legend.base.Nullable String with) {
        String filled = text;
        for (Map.Entry<String, String> clean : CLEAN.entrySet()) {
            filled = filled.replace(clean.getKey(), clean.getKey().equals(slot) ? with : clean.getValue());
        }
        return filled;
    }

    private static String model(Shape shape, @com.legend.base.Nullable Break broken) {
        String sets = broken == null ? fill(shape.sets(), null, null) : fill(shape.sets(), broken.slot(),
                broken.text());
        assertTrue(MODEL.contains(SETS_GO_HERE));
        return MODEL.replace(SETS_GO_HERE, sets);
    }

    /** What a query came to: its SQL, or the words it was refused in. */
    private record Outcome(@com.legend.base.Nullable String sql, @com.legend.base.Nullable String refusal) {
        static Outcome of(PureModelContext ctx, Shape shape, Query query) {
            try {
                return new Outcome(Compiler.query(ctx, query.text().replace("<M>", shape.mapping())).plan("w::RT")
                        .sql(), null);
            } catch (RuntimeException e) {
                return new Outcome(null, e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
    }

    private static PureModelContext build(String model) {
        return (PureModelContext) Compiler.compileModel(model);
    }

    private static List<String> failures(String model) {
        return Compiler.compileFailures(model, Edition.LITE).stream().map(e -> String.valueOf(e.getMessage())).toList();
    }

    private static final String EVERY_OTHER = "every other query that reads the person's set";

    /** Where a query that does not read the broken thing is refused all the same, in the break's words: louder than
     *  it need be, never a wrong answer. By shape and break: the queries, or {@link #EVERY_OTHER}. An entry leaves
     *  when its queries answer; none joins but as the design is amended. */
    private static final Map<String, String> LOUDER_THAN_NEEDED = louderThanNeeded();

    private static Map<String, String> louderThanNeeded() {
        Map<String, String> louder = new TreeMap<>();
        // a join a class mapping's line names: the set's function writes its joins when it is built, so a join
        // the typer refuses is refused where any query reads the set
        for (String shape : List.of("plain", "included", "distinct", "extends, break in the parent",
                "extends, break in the child", "embedded, otherwise a join", "routed, break in the firm's root set",
                "routed, break in the set routed to", "union, first member", "union, second member",
                "routed to a union's members, break in a member")) {
            louder.put(shape + " / the join: an unknown function", EVERY_OTHER);
        }
        // a union reads each member's every line to align them: a member's break is the class's (the break of two
        // lines for a property of many values, 2026-12-18: the mapped-twice rule, the design's amendment)
        for (String member : List.of("union, first member", "union, second member")) {
            for (String broken : List.of("name: a formula of the wrong type", "name: an unknown function",
                    "name: a column of another table", "born: a text column", "kind: another enumeration's mapping",
                    "nicks: one column for one or more", "name: two lines", "nicks: two lines")) {
                louder.put(member + " / " + broken, EVERY_OTHER);
            }
        }
        // the same of a union's member read through the person's routes to the members: every read of the firms,
        // and through the firm, whatever it reads there (the kind joined 2026-12-19, the fifth audit of PR #336)
        for (String broken : List.of("legal: a formula of the wrong type", "legal: an unknown function",
                "legal: two lines")) {
            louder.put("routed to a union's members, break in a member / " + broken, "age where a firm of that id"
                    + " exists; age where the firm's id; age where there is a firm; firms' id; graph: age and the"
                    + " firm's id; graph: firms' id; how many firms; name and the firm's id; the firm's id;"
                    + " the firms' ids");
        }
        // an association's mapping is one function of both directions: the other direction's queries too
        for (String broken : List.of("an unknown function", "a function lite does not support")) {
            louder.put("association mapping / the join: " + broken, "firms' id where staff of that age exist;"
                    + " firms' id where staff of that name exist; firms' staff's ages; firms' staff's names");
        }
        // a ~distinct set lists its columns before its lines: a column of another table is refused there
        louder.put("distinct / name: a column of another table", EVERY_OTHER);
        // and is distinct by the values its lines compute, so a value that cannot be computed is every query's
        // (2026-12-24, the user's ruling on #517, "Yes, both": the design's amendment of that day)
        louder.put("distinct / name: an unknown function", EVERY_OTHER);
        for (String line : List.of("name", "born", "kind", "nicks", "the join")) {
            louder.put("distinct / " + line + ": a function lite does not support", EVERY_OTHER);
        }
        // an embedded block and the join it takes for what it does not map are one line of one property
        louder.put("embedded, otherwise a join / the join: a function lite does not support", "age and the firm's"
                + " legal; age where a firm of that legal exists; age where the firm's legal; age where there is a"
                + " firm; the firm's legal; the firm's legal, derived; the firms' legals");
        return louder;
    }

    @Test
    @DisplayName("one thing broken: a query that reads it is refused, any other plans the clean model's SQL")
    void aBrokenThingIsRefusedWhereReadAndChangesNothingElse() {
        List<String> wrong = new ArrayList<>();
        Map<String, String> louder = new TreeMap<>();
        for (Shape shape : SHAPES) {
            String cleanModel = model(shape, null);
            assertEquals(List.of(), failures(cleanModel), shape.name());
            Map<Query, Outcome> clean = new LinkedHashMap<>();
            for (Query query : QUERIES) {
                clean.put(query, Outcome.of(build(cleanModel), shape, query));
            }
            for (Break broken : BREAKS) {
                if (!shape.sets().contains(broken.slot())) {
                    continue;
                }
                String cell = shape.name() + " / " + broken.name();
                String model = model(shape, broken);
                // lite's own compile check types the set and refuses a mistake; the grid is of a model no check compiled
                assertEquals(broken.fails(), !failures(model).isEmpty(), cell + ": lite's own compile check");
                // each query alone on a model just built, and all of them on one model in both orders
                PureModelContext forward = build(model);
                Map<Query, Outcome> inOrder = new LinkedHashMap<>();
                for (Query query : QUERIES) {
                    inOrder.put(query, Outcome.of(forward, shape, query));
                }
                PureModelContext backward = build(model);
                Map<Query, Outcome> reversed = new LinkedHashMap<>();
                for (Query query : QUERIES.reversed()) {
                    reversed.put(query, Outcome.of(backward, shape, query));
                }
                Set<String> refusedUnread = new TreeSet<>();
                Set<String> answeredUnread = new TreeSet<>();
                for (Query query : QUERIES) {
                    Outcome alone = Outcome.of(build(model), shape, query);
                    String at = cell + " / " + query.name();
                    if (!alone.equals(inOrder.get(query)) || !alone.equals(reversed.get(query))) {
                        wrong.add(at + ": the order of queries changes it: alone " + alone + ", in order "
                                + inOrder.get(query) + ", reversed " + reversed.get(query));
                    }
                    Outcome was = clean.get(query);
                    boolean reads = shape.reads(query, broken);
                    if (was.sql() == null) {
                        // the clean model does not answer this query in this shape: the broken one must not either
                        if (alone.sql() != null) {
                            wrong.add(at + ": ANSWERED what the clean model refuses (" + was.refusal() + "): "
                                    + alone.sql());
                        }
                    } else if (alone.sql() != null) {
                        if (reads) {
                            wrong.add(at + ": ANSWERED though it reads the broken thing: " + alone.sql());
                        } else if (!shape.comparable(alone.sql()).equals(shape.comparable(was.sql()))) {
                            wrong.add(at + ": DIFFERENT SQL\n      clean:  " + was.sql() + "\n      broken: "
                                    + alone.sql());
                        } else if (query.reads().contains("person")) {
                            answeredUnread.add(query.name());
                        }
                    } else if (!broken.wordedAs(alone.refusal())) {
                        wrong.add(at + ": refused in other words: " + alone.refusal());
                    } else if (!reads) {
                        refusedUnread.add(query.name());
                    }
                }
                if (!refusedUnread.isEmpty()) {
                    louder.put(cell, answeredUnread.isEmpty() ? EVERY_OTHER : String.join("; ", refusedUnread));
                }
            }
        }
        assertEquals(List.of(), wrong);
        assertEquals(LOUDER_THAN_NEEDED, louder);
    }

    @Test
    @DisplayName("the grid is live: every shape's clean model answers most of the queries")
    void theGridIsLive() {
        for (Shape shape : SHAPES) {
            PureModelContext ctx = build(model(shape, null));
            List<String> unanswered = new ArrayList<>();
            for (Query query : QUERIES) {
                Outcome outcome = Outcome.of(ctx, shape, query);
                if (outcome.sql() == null) {
                    unanswered.add(query.name() + " -> " + outcome.refusal());
                }
            }
            assertTrue(unanswered.size() <= QUERIES.size() / 3, shape.name() + ": " + unanswered);
        }
    }
}
