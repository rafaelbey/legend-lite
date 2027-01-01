"""Writes the probe models of RESULTS.md beside this file: `python3 generate.py <directory>`.

Each is `../engine-queries/d14_routed_twice_two_joins.pure` (the seeded model: four people, a filter that leaves
three, an in-memory H2) with a third firm, id 30, so that the join by age finds one for Ann, and the person's and
the firm's class mappings as its row below writes them."""
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent
OUT = pathlib.Path(sys.argv[1])
OUT.mkdir(parents=True, exist_ok=True)


def swap(text, old, new):
    assert old in text, old
    return text.replace(old, new)


BASE = (HERE.parent / 'engine-queries' / 'd14_routed_twice_two_joins.pure').read_text()
BASE = swap(BASE, "'INSERT INTO FIRM VALUES (1, \\'Acme\\'), (2, \\'Bolt\\');'",
            "'INSERT INTO FIRM VALUES (1, \\'Acme\\'), (2, \\'Bolt\\'), (30, \\'Thirty\\');'")
TWO_LINES = "    firm[f2]: [w::DB] @PersonFirm,\n    firm[f2]: [w::DB] @PersonFirmByAge\n"
FIRM_SETS = """  *w::Firm: Relational
  {
    ~mainTable [w::DB] FIRM
    legal: [w::DB] FIRM.LEGAL
  }
  w::Firm[f2]: Relational
  {
    ~mainTable [w::DB] FIRM
    legal: [w::DB] FIRM.LEGAL
  }
"""
FIRM_UNION = """  *w::Firm: Operation
  {
    meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(f1, f2)
  }
  w::Firm[f1]: Relational
  {
    ~filter [w::DB] Small
    ~mainTable [w::DB] FIRM
    legal: [w::DB] FIRM.LEGAL
  }
  w::Firm[f2]: Relational
  {
    ~filter [w::DB] Big
    ~mainTable [w::DB] FIRM
    legal: [w::DB] FIRM.LEGAL
  }
"""
ADULTS = "  Filter Adults(PERSON.AGE >= 18)\n"
A, B = "[w::DB] @PersonFirm", "[w::DB] @PersonFirmByAge"


def lines(*each):
    return "".join("    " + line + (",\n" if i < len(each) - 1 else "\n") for i, line in enumerate(each))


def write(name, text):
    (OUT / (name + '.pure')).write_text(text)


# one set of the person's: where the two lines stand
for name, (firm, union) in {
    'y0_control_one_join': (lines("firm: " + A), False),
    'y0b_control_by_age': (lines("firm: " + B), False),
    'y1_unrouted_two_joins': (lines("firm: " + A, "firm: " + B), False),
    'y1r_unrouted_two_joins_reversed': (lines("firm: " + B, "firm: " + A), False),
    'y1s_unrouted_same_join_twice': (lines("firm: " + A, "firm: " + A), False),
    'y2_root_id_two_joins': (lines("firm[w_Firm]: " + A, "firm[w_Firm]: " + B), False),
    'y3_unrouted_then_root_id_other_join': (lines("firm: " + A, "firm[w_Firm]: " + B), False),
    'y4_named_set_two_joins': (lines("firm[f2]: " + A, "firm[f2]: " + B), False),
    'u0_control_union_routes': (lines("firm[f1]: " + A, "firm[f2]: " + A), True),
    'u1_union_member_two_joins': (lines("firm[f1]: " + A, "firm[f1]: " + B, "firm[f2]: " + A), True),
    'u2_union_member_same_join_twice': (lines("firm[f1]: " + A, "firm[f1]: " + A, "firm[f2]: " + A), True),
    'u3_union_unrouted_two_joins': (lines("firm: " + A, "firm: " + B), True),
    # the two lines with a line to another set between them (after the sixth audit of PR #336)
    'n1_union_member_same_join_twice_a_line_between':
        (lines("firm[f1]: " + A, "firm[f2]: " + A, "firm[f1]: " + A), True),
    'n2_union_member_two_joins_a_line_between':
        (lines("firm[f1]: " + A, "firm[f2]: " + A, "firm[f1]: " + B), True),
    'n3_unrouted_two_joins_a_line_between': (lines("firm: " + A, "firm[f2]: " + A, "firm: " + B), False),
    'n4_embedded_twice_a_line_between':
        (lines("firm ( legal: [w::DB] PERSON.NAME )", "firm[f2]: " + A, "firm ( legal: [w::DB] PERSON.K )"), False),
}.items():
    text = swap(BASE, TWO_LINES, firm)
    if union:
        text = swap(swap(text, FIRM_SETS, FIRM_UNION), ADULTS,
                    ADULTS + "  Filter Small(FIRM.ID < 2)\n  Filter Big(FIRM.ID >= 2)\n")
    write(name, text)

CONTROL = swap(BASE, TWO_LINES, lines("firm: " + A))
PERSON = """  *w::Person: Relational
  {
    ~filter [w::DB] Adults
    ~mainTable [w::DB] PERSON
    name: [w::DB] PERSON.NAME,
    age: [w::DB] PERSON.AGE,
    born: [w::DB] PERSON.BORN,
    kind: EnumerationMapping KM: [w::DB] PERSON.K,
    firm: [w::DB] @PersonFirm
  }
"""
NAME = "name: [w::DB] PERSON.NAME"


def extended(parent, child):
    return ("""  w::Person[p0]: Relational
  {
    ~filter [w::DB] Adults
    ~mainTable [w::DB] PERSON
    age: [w::DB] PERSON.AGE,
    born: [w::DB] PERSON.BORN,
    kind: EnumerationMapping KM: [w::DB] PERSON.K,
""" + ",\n".join("    " + line for line in parent) + "\n  }\n"
            + "  *w::Person[c0] extends [p0]: Relational\n  {\n" + ",\n".join("    " + line for line in child)
            + "\n  }\n")


# the person's root set extending another: the parent's lines, and the child's own
AGE = "age: [w::DB] PERSON.AGE"
for name, sets in {
    'x0_control_extends': extended([NAME, "firm: " + A], [AGE]),
    'x1_parent_unrouted_child_root_id': extended([NAME, "firm: " + A], ["firm[w_Firm]: " + B]),
    'x1b_parent_unrouted_child_unrouted': extended([NAME, "firm: " + A], ["firm: " + B]),
    'x2_parent_two_joins_child_none': extended([NAME, "firm: " + A, "firm: " + B], [AGE]),
    'x3_parent_two_joins_child_one': extended([NAME, "firm: " + A, "firm: " + B], ["firm: " + A]),
    'x4_parent_name_twice_child_none': extended([NAME, "name: [w::DB] PERSON.BORN_TEXT", "firm: " + A], [AGE]),
    'x5_parent_name_twice_child_one': extended([NAME, "name: [w::DB] PERSON.BORN_TEXT", "firm: " + A], [NAME]),
    'x6_child_two_joins': extended([NAME, "firm: " + A], ["firm: " + A, "firm: " + B]),
}.items():
    write(name, swap(CONTROL, PERSON, sets))

# the firm embedded in the person's row, its address a class reached by a join from the person's table
EMBEDDED = swap(CONTROL, "Class w::Firm { legal: String[0..1]; }",
                "Class w::Addr { city: String[0..1]; }\nClass w::Firm { legal: String[0..1]; addr: w::Addr[0..1]; }")
EMBEDDED = swap(EMBEDDED, "  Table OTHER (ID INTEGER PRIMARY KEY, X INTEGER)\n",
                "  Table OTHER (ID INTEGER PRIMARY KEY, X INTEGER)\n"
                "  Table ADDR (ID INTEGER PRIMARY KEY, CITY VARCHAR(200))\n"
                "  Join PersonAddr(PERSON.FIRM_ID = ADDR.ID)\n  Join PersonAddrByAge(PERSON.AGE = ADDR.ID)\n")
EMBEDDED = swap(EMBEDDED, "'DROP TABLE IF EXISTS OTHER2;',",
                "'DROP TABLE IF EXISTS OTHER2;', 'DROP TABLE IF EXISTS ADDR;',"
                " 'CREATE TABLE ADDR (ID INTEGER PRIMARY KEY, CITY VARCHAR(200));',"
                " 'INSERT INTO ADDR VALUES (1, \\'Oslo\\'), (2, \\'Rome\\'), (30, \\'Lima\\');',")
EMBEDDED = swap(EMBEDDED, "  *w::Firm: Relational",
                "  *w::Addr: Relational\n  {\n    ~mainTable [w::DB] ADDR\n    city: [w::DB] ADDR.CITY\n  }\n"
                "  *w::Firm: Relational")
LEGAL = "legal: [w::DB] PERSON.NAME"
ADDR, ADDR_BY_AGE = "addr: [w::DB] @PersonAddr", "addr: [w::DB] @PersonAddrByAge"
for name, inside in {
    'e0_control_embedded_inner_join': [LEGAL, ADDR],
    'e1_embedded_inner_two_joins': [LEGAL, ADDR, ADDR_BY_AGE],
    'e2_embedded_inner_same_join_twice': [LEGAL, ADDR, ADDR],
    'e3_embedded_inner_legal_twice': [LEGAL, "legal: [w::DB] PERSON.BORN_TEXT", ADDR],
}.items():
    write(name, swap(EMBEDDED, "    firm: [w::DB] @PersonFirm\n", "    firm ( " + ", ".join(inside) + " )\n"))
