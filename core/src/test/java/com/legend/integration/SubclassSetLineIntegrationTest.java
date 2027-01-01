package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.exec.Sessions;
import com.legend.testbackend.Fixture;
import com.legend.testing.Lean;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A property's line that names a set of a SUBCLASS of the property's class ({@code staff[e]}, an Employee's set for a
 *  Person): its rows are that set's, never the class's root set's. The answers are legend-engine 4.145.0's. */
class SubclassSetLineIntegrationTest extends AbstractDatabaseTest {

    private static final String MODEL = """
            ###Pure
            Class t::Person { id: Integer[1]; name: String[1]; }
            Class t::Employee extends t::Person { grade: String[0..1]; boss: t::Person[0..1]; }
            Class t::Manager extends t::Employee { level: Integer[0..1]; }
            Class t::Thing { id: Integer[1]; }
            Class t::Special extends t::Thing { tag: String[0..1]; }
            Class t::Desk { id: Integer[1]; staff: t::Person[*]; thing: t::Thing[0..1]; lead: t::Person[0..1]; }
            Class t::Office { id: Integer[1]; desk: t::Desk[1]; }
            Association t::DeskSitter { sitter: t::Person[0..1]; desks: t::Desk[*]; }
            ###Relational
            Database t::DB
            (
              Table DESK (ID INTEGER PRIMARY KEY, EMP INTEGER)
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))
              Table EMPLOYEE (ID INTEGER PRIMARY KEY, NAME VARCHAR(20), GRADE VARCHAR(9), DESK INTEGER, LEVEL INTEGER, BOSS INTEGER)
              Join DeskEmp(DESK.EMP = EMPLOYEE.ID)
              Join DeskPerson(DESK.EMP = PERSON.ID)
              Join DeskStaff(DESK.ID = EMPLOYEE.DESK)
              Join Boss(EMPLOYEE.BOSS = {target}.ID)
              Filter HasLevel(EMPLOYEE.LEVEL is not null)
            )
            ###Mapping
            Mapping t::People
            (
              *t::Person[p]: Relational { ~mainTable [t::DB]PERSON id: [t::DB]PERSON.ID, name: [t::DB]PERSON.NAME }
              *t::Employee[e]: Relational { ~mainTable [t::DB]EMPLOYEE id: [t::DB]EMPLOYEE.ID, name: [t::DB]EMPLOYEE.NAME, grade: [t::DB]EMPLOYEE.GRADE, boss[e]: [t::DB]@Boss }
              *t::Manager[m]: Relational { ~filter [t::DB]HasLevel ~mainTable [t::DB]EMPLOYEE id: [t::DB]EMPLOYEE.ID, name: [t::DB]EMPLOYEE.NAME, grade: [t::DB]EMPLOYEE.GRADE, level: [t::DB]EMPLOYEE.LEVEL }
              *t::Special[s]: Relational { ~mainTable [t::DB]EMPLOYEE id: [t::DB]EMPLOYEE.ID, tag: [t::DB]EMPLOYEE.GRADE }
            )
            Mapping t::M
            (
              include t::People
              *t::Desk[d]: Relational { ~mainTable [t::DB]DESK id: [t::DB]DESK.ID, staff[e]: [t::DB]@DeskStaff, thing[s]: [t::DB]@DeskEmp, lead[m]: [t::DB]@DeskEmp }
              *t::Office: Relational { ~mainTable [t::DB]DESK id: [t::DB]DESK.ID, desk () Inline[d] }
              t::DeskSitter: Relational { AssociationMapping ( sitter[d, e]: [t::DB]@DeskEmp, desks[e, d]: [t::DB]@DeskEmp ) }
            )
            ###Connection
            RelationalDatabaseConnection t::C { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::C ] ]; }
            """;

    @BeforeEach
    void setUp() {
        connection = backend().openSession();
        try (Fixture f = Fixture.on(connection)) {
            f.seed(com.legend.Compiler.parseModel(MODEL).elements(), Map.of(
                    "DESK", List.of(List.of("1", "10"), List.of("2", "11"), Arrays.asList("3", null), List.of("4", "12")),
                    "PERSON", List.of(List.of("10", "p-ten"), List.of("11", "p-eleven"), List.of("13", "p-thirteen")),
                    "EMPLOYEE", List.of(List.of("10", "e-ten", "A", "1", "3", "12"),
                            Arrays.asList("12", "e-twelve", null, "1", null, "10"),
                            Arrays.asList("13", "e-13", "B", "2", "1", null))));
        }
    }

    @AfterEach
    void tearDown() {
        if (connection != null && !Sessions.closed(connection)) {
            connection.close();
        }
    }

    private String rows(String query) {
        return Lean.run(MODEL, query, "t::RT", connection).rows().toString();
    }

    /** A to-one line whose set filters its rows: desk 4's employee is no manager. */
    @Test
    void toOne_andACastToTheSubclass() {
        assertEquals("[[1, e-ten, 3], [2, null, null], [3, null, null], [4, null, null]]",
                rows("t::Desk.all()->project(~[id: x|$x.id, n: x|$x.lead.name, l: x|$x.lead->subType(@t::Manager).level])"
                        + "->sort(~id->ascending())"));
        assertEquals("[[1, A], [2, null], [3, null], [4, null]]",
                rows("t::Desk.all()->project(~[id: x|$x.id, g: x|$x.lead->subType(@t::Employee).grade])"
                        + "->sort(~id->ascending())"));
    }

    @Test
    void toMany() {
        assertEquals("[[1, e-ten], [1, e-twelve], [2, e-13], [3, null], [4, null]]",
                rows("t::Desk.all()->project(~[id: x|$x.id, n: x|$x.staff.name])"
                        + "->sort([~id->ascending(), ~n->ascending()])"));
        assertEquals("[[2]]", rows("t::Desk.all()->filter(x|$x.staff->exists(s|$s.name == 'e-13'))"
                + "->project(~[id: x|$x.id])"));
    }

    @Test
    void anAssociationsLine() {
        assertEquals("[[1, e-ten], [2, null], [3, null], [4, e-twelve]]",
                rows("t::Desk.all()->project(~[id: x|$x.id, n: x|$x.sitter.name])->sort(~id->ascending())"));
        assertEquals("[[1]]", rows("t::Desk.all()->filter(x|$x.sitter.name == 'e-ten')->project(~[id: x|$x.id])"));
        assertEquals("[[2], [3]]", rows("t::Desk.all()->filter(x|$x.sitter->isEmpty())->project(~[id: x|$x.id])"
                + "->sort(~id->ascending())"));
    }

    /** The subclass's own property, itself a line of the same kind, read through the cast. */
    @Test
    void aNavigationOfTheSubclass() {
        assertEquals("[[1, e-twelve], [2, null], [3, null], [4, e-ten]]",
                rows("t::Desk.all()->project(~[id: x|$x.id, n: x|$x.sitter->subType(@t::Employee).boss.name])"
                        + "->sort(~id->ascending())"));
        assertEquals("[[10, e-twelve, e-ten], [12, e-ten, e-twelve], [13, null, null]]",
                rows("t::Employee.all()->project(~[id: x|$x.id, n: x|$x.boss.name,"
                        + " b: x|$x.boss->subType(@t::Employee).boss.name])->sort(~id->ascending())"));
    }

    @Test
    void aGraphFetch_andTheClassItself() {
        // a desk's staff have no order
        assertEquals("[[{\"id\":1,\"sitter\":{\"name\":\"e-ten\"},\"staff\":[{\"id\":10},{\"id\":12}]}]]",
                rows("t::Desk.all()->filter(x|$x.id == 1)->graphFetch(#{t::Desk{id,sitter{name},staff{id}}}#)"
                        + "->serialize(#{t::Desk{id,sitter{name},staff{id}}}#)")
                        .replace("{\"id\":12},{\"id\":10}", "{\"id\":10},{\"id\":12}"));
        assertEquals("[[10, p-ten], [11, p-eleven], [13, p-thirteen]]",
                rows("t::Person.all()->project(~[id: x|$x.id, n: x|$x.name])->sort(~id->ascending())"));
    }

    /** Several lines of one property go to the class's root set, the one written first or not; a subclass's set is not
     *  that, so with no line to the root there is nothing to read. */
    @Test
    void besideAnotherLine() {
        String staff = "staff[e]: [t::DB]@DeskStaff";
        String sitter = "sitter[d, e]: [t::DB]@DeskEmp";
        String staffOfRoot = "staff[p]: [t::DB]@DeskPerson";
        String sitterOfRoot = "sitter[d, p]: [t::DB]@DeskPerson";
        for (boolean first : List.of(true, false)) {
            String model = MODEL.replace(staff, first ? staffOfRoot + ", " + staff : staff + ", " + staffOfRoot)
                    .replace(sitter, first ? sitterOfRoot + ", " + sitter : sitter + ", " + sitterOfRoot);
            // a grouped set emits its joins in a stage of its own, over the groups
            String grouped = model.replace("*t::Desk[d]: Relational { ",
                    "*t::Desk[d]: Relational { ~groupBy([t::DB]DESK.ID, [t::DB]DESK.EMP) ");
            for (String each : List.of(model, grouped)) {
                for (String property : List.of("staff", "sitter")) {
                    assertEquals("[[1, p-ten], [2, p-eleven], [3, null], [4, null]]", Lean.run(each,
                            "t::Desk.all()->project(~[id: x|$x.id, n: x|$x." + property
                                    + ".name])->sort(~id->ascending())",
                            "t::RT", connection).rows().toString(), property + ", the root's line first: " + first
                                    + (each == grouped ? ", grouped" : ""));
                }
            }
            org.junit.jupiter.api.Assertions.assertNotEquals(model, grouped);
        }
        String noRoot = MODEL.replace(staff, staff + ", staff[m]: [t::DB]@DeskEmp")
                .replace(sitter, sitter + ", sitter[d, m]: [t::DB]@DeskEmp");
        for (String property : List.of("staff", "sitter")) {
            RuntimeException refused = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                    () -> Lean.run(noRoot, "t::Desk.all()->project(~[n: x|$x." + property + ".name])", "t::RT",
                            connection));
            org.junit.jupiter.api.Assertions.assertTrue(refused.getMessage().contains(
                    "every route of a navigation into 't::Person' pins a set outside the class's root"),
                    refused.getMessage());
        }
    }

    /** A line that names no set goes to the root, no set having the default id; so it does in a set spliced by an
     *  {@code Inline}. */
    @Test
    void besideALineThatNamesNoSet() {
        String staff = "staff[e]: [t::DB]@DeskStaff";
        String unnamed = "staff: [t::DB]@DeskPerson";
        for (String lines : List.of(staff + ", " + unnamed, unnamed + ", " + staff)) {
            String model = MODEL.replace(staff, lines);
            assertEquals("[[1, p-ten], [2, p-eleven], [3, null], [4, null]]", Lean.run(model,
                    "t::Desk.all()->project(~[id: x|$x.id, n: x|$x.staff.name])->sort(~id->ascending())", "t::RT",
                    connection).rows().toString(), lines);
            assertEquals("[[1, p-ten], [2, p-eleven], [3, null], [4, null]]", Lean.run(model,
                    "t::Office.all()->project(~[id: x|$x.id, n: x|$x.desk.staff.name])->sort(~id->ascending())", "t::RT",
                    connection).rows().toString(), "inline, " + lines);
        }
    }
}
