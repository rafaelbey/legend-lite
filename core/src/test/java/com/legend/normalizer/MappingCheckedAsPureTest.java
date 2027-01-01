// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.compiler.element.PureModelContext;
import com.legend.compiler.spec.edition.Edition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lite's own compile check of a mapping, and what a query is told where no compile check ran (the normalizer on
 * demand, {@code docs/designs/2026-12-16-normalizer-on-demand.md}, amended 2026-12-18, the compile check by
 * edition): in lite's edition the check refuses what legend-pure refuses of a mapping's names and structure, and
 * types every function, a relational set's among them; in legend-pure's and legend-engine's editions it checks as
 * each of them does ({@code MappingCheckedByEditionTest}, the edge's, whose rows those editions are). In every
 * edition a relational set is typed when a query first reads it, a refusal landing on its property.
 *
 * <p>The probes are the record's ({@code docs/records/normalizer-on-demand-2026-12-16/FOLLOW_PURE.md} and
 * {@code probes/three-compilers/}): one clean model and one mistake a copy, each run through legend-pure 5.99.0's own
 * compiler, legend-engine 4.145.0's and lite's on 2026-12-18. {@code pureRefuses} is legend-pure's verdict as run.
 */
class MappingCheckedAsPureTest {

    static final String MODEL = """
            ###Pure
            Enum w::Kind { A, B }
            Class w::Person { name: String[1]; age: Integer[0..1]; born: StrictDate[0..1]; kind: w::Kind[0..1];
              nicks: String[*]; }
            Class w::Firm { legal: String[0..1]; }
            Association w::PersonFirm { firm: w::Firm[0..1]; staff: w::Person[*]; }
            Class w::Src { name: String[1]; age: Integer[0..1]; nick: String[0..1]; }
            Class w::Tgt { name: String[1]; age: Integer[0..1]; }

            ###Relational
            Database w::DB
            (
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(200), AGE INTEGER, BORN DATE,
                BORN_TEXT VARCHAR(10), K VARCHAR(10), FIRM_ID INTEGER)
              Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(200))
              Table OTHER (ID INTEGER PRIMARY KEY, X INTEGER)
              Table OTHER2 (ID INTEGER PRIMARY KEY, Y INTEGER)
              Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)
              Join Other(OTHER.X = OTHER2.ID)
              Filter Adults(PERSON.AGE >= 18)
            )

            ###Mapping
            Mapping w::M
            (
              w::Kind: EnumerationMapping KM { A: 'a', B: 'b' }
              *w::Person: Relational
              {
                ~filter [w::DB] Adults
                ~mainTable [w::DB] PERSON
                name: [w::DB] PERSON.NAME,
                age: [w::DB] PERSON.AGE,
                born: [w::DB] PERSON.BORN,
                kind: EnumerationMapping KM: [w::DB] PERSON.K,
                firm: [w::DB] @PersonFirm
              }
              *w::Firm: Relational
              {
                ~mainTable [w::DB] FIRM
                legal: [w::DB] FIRM.LEGAL
              }
            )

            ###Mapping
            Mapping w::M2
            (
              *w::Tgt: Pure
              {
                ~src w::Src
                name: $src.name,
                age: $src.age
              }
            )
            ###Connection
            RelationalDatabaseConnection w::Conn { store: w::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }

            ###Runtime
            Runtime w::RT { mappings: [w::M]; connections: [ w::DB: [ c0: w::Conn ] ]; }
            """;

    /**
     * One mistake.
     *
     * @param id          the probe's file in the record
     * @param mistake     what is wrong
     * @param pureRefuses whether legend-pure's compiler refuses the model
     * @param liteRefusal what lite says of the mapping's names and structure, as legend-pure's edition's check
     *                    says it, or null when that check compiles the model
     * @param swaps       the clean model's text and what replaces it, in pairs
     */
    record Probe(String id, String mistake, boolean pureRefuses,
            @com.legend.base.Nullable String liteRefusal, String... swaps) {

        String model() {
            String text = MODEL;
            for (int i = 0; i < swaps.length; i += 2) {
                assertTrue(text.contains(swaps[i]), id + ": the clean model has no " + swaps[i]);
                text = text.replace(swaps[i], swaps[i + 1]);
            }
            return text;
        }
    }

    static final List<Probe> PROBES = List.of(
            new Probe("n1_unknown_column", "a column the table does not have",
                    true, "Can't find column 'NAMEX'",
                    "name: [w::DB] PERSON.NAME,",
                    "name: [w::DB] PERSON.NAMEX,"),
            new Probe("n2_unknown_table", "a main table the database does not have",
                    true, "Can't find table 'PERSONX'",
                    "~mainTable [w::DB] PERSON\n",
                    "~mainTable [w::DB] PERSONX\n"),
            new Probe("n3_unknown_join", "a join the database does not have",
                    true, "Join 'NoJoin' not found in db 'w::DB'",
                    "firm: [w::DB] @PersonFirm",
                    "firm: [w::DB] @NoJoin"),
            new Probe("n4_unknown_property", "a property the class does not have",
                    true, "Can't find property 'nome' in [Person, Any]",
                    "name: [w::DB] PERSON.NAME,",
                    "name: [w::DB] PERSON.NAME,\n"
                        + "    nome: [w::DB] PERSON.NAME,"),
            new Probe("n5_unknown_enum_mapping", "an enumeration mapping the mapping does not have",
                    true, "enum-mapped property 'kind' references unknown enum mapping 'KX'",
                    "EnumerationMapping KM: [w::DB] PERSON.K",
                    "EnumerationMapping KX: [w::DB] PERSON.K"),
            new Probe("n6_unknown_class", "a mapped class the model does not have",
                    true, "Unknown type: 'w::Nobody' is not a known primitive, class, or enum",
                    "*w::Firm: Relational",
                    "*w::Nobody: Relational"),
            new Probe("n7_unknown_filter", "a filter the database does not have",
                    true, "~filter 'NoFilter' not found in db 'w::DB'; class=w::Person, mapping=w::M",
                    "~filter [w::DB] Adults",
                    "~filter [w::DB] NoFilter"),
            new Probe("n8_unknown_enum_value", "an enumeration mapping of a value the enumeration does not have",
                    true, "EnumerationMapping 'KM' maps value 'Z' which enumeration 'w::Kind' does not declare",
                    "A: 'a', B: 'b'",
                    "A: 'a', Z: 'z'"),
            new Probe("t1_varchar_to_date", "a VARCHAR column for a StrictDate property",
                    false, null,
                    "born: [w::DB] PERSON.BORN,",
                    "born: [w::DB] PERSON.BORN_TEXT,"),
            new Probe("t2_int_to_string", "an INTEGER column for a String property",
                    false, null,
                    "name: [w::DB] PERSON.NAME,",
                    "name: [w::DB] PERSON.ID,"),
            new Probe("t2b_varchar_to_int", "a VARCHAR column for an Integer property",
                    false, null,
                    "age: [w::DB] PERSON.AGE,",
                    "age: [w::DB] PERSON.NAME,"),
            new Probe("t3_multiplicity", "a String[1..*] property mapped to one column",
                    false, null,
                    "nicks: String[*];",
                    "nicks: String[1..*];",
                    "name: [w::DB] PERSON.NAME,",
                    "name: [w::DB] PERSON.NAME,\n"
                        + "    nicks: [w::DB] PERSON.NAME,"),
            new Probe("t4_class_to_column", "a class-typed property mapped to a column",
                    true, "property 'firm' of 'w::Person' is of the class 'w::Firm', not a data type, but its",
                    "firm: [w::DB] @PersonFirm",
                    "firm: [w::DB] PERSON.FIRM_ID"),
            new Probe("t5_primitive_to_join", "a primitive property mapped to a bare join",
                    true, "property 'name' of 'w::Person' returns a data type, but it is mapped to a join",
                    "name: [w::DB] PERSON.NAME,",
                    "name: [w::DB] @PersonFirm,"),
            new Probe("t6_formula_wrong_type", "an Integer formula for a String property",
                    false, null,
                    "name: [w::DB] PERSON.NAME,",
                    "name: plus([w::DB] PERSON.AGE, 1),"),
            new Probe("t7_formula_unknown_fn", "a formula calling a function nothing defines",
                    false, null,
                    "name: [w::DB] PERSON.NAME,",
                    "name: noSuchFn([w::DB] PERSON.NAME),"),
            new Probe("t8_join_mixed_types", "a join comparing a VARCHAR column with an INTEGER column",
                    false, null,
                    "Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)",
                    "Join PersonFirm(PERSON.NAME = FIRM.ID)"),
            new Probe("t9_join_unknown_fn", "a join calling a function nothing defines",
                    false, null,
                    "Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)",
                    "Join PersonFirm(noSuchFn(PERSON.FIRM_ID) = FIRM.ID)"),
            new Probe("t9b_join_unknown_column", "a join naming a column its table does not have",
                    true, "The column 'FIRM_IDX' can't be found in the table 'PERSON'",
                    "Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)",
                    "Join PersonFirm(PERSON.FIRM_IDX = FIRM.ID)"),
            new Probe("t10_filter_not_boolean", "a store filter whose condition is not Boolean",
                    true, "The filter 'Adults' of the database 'w::DB' is not a condition: a filter compares,",
                    "Filter Adults(PERSON.AGE >= 18)",
                    "Filter Adults(PERSON.AGE)"),
            new Probe("t10b_filter_unknown_fn", "a store filter calling a function nothing defines",
                    false, null,
                    "Filter Adults(PERSON.AGE >= 18)",
                    "Filter Adults(noSuchFn(PERSON.AGE) >= 18)"),
            new Probe("t11_join_not_connected", "a join that does not touch the set's table",
                    true, "the join 'Other' does not join the table 'PERSON', which its chain has reached",
                    "firm: [w::DB] @PersonFirm",
                    "firm: [w::DB] @Other"),
            new Probe("t12_enum_on_int_column", "an enumeration mapping of text values read from an INTEGER column",
                    false, null,
                    "EnumerationMapping KM: [w::DB] PERSON.K",
                    "EnumerationMapping KM: [w::DB] PERSON.AGE"),
            new Probe("m2_m2m_wrong_type", "M2M: an Integer value for a String property",
                    true, "property 'name' of 'w::Tgt': expected String, got Integer",
                    "name: $src.name,",
                    "name: $src.age,"),
            new Probe("m3_m2m_multiplicity", "M2M: a [0..1] value for a [1] property",
                    true, "property 'name' of 'w::Tgt' declares multiplicity",
                    "name: $src.name,",
                    "name: $src.nick,"),
            new Probe("m4_m2m_unknown_fn", "M2M: a transform calling a function nothing defines",
                    true, "unknown function 'noSuchFn'",
                    "name: $src.name,",
                    "name: $src.name->noSuchFn(),"),
            new Probe("m5_m2m_filter_not_boolean", "M2M: a filter that is not Boolean",
                    true, "expected Boolean, got String",
                    "~src w::Src\n",
                    "~src w::Src\n"
                        + "    ~filter $src.name\n"),
            new Probe("m6_m2m_unknown_src", "M2M: a source class the model does not have",
                    true, "'w::Nope' is not a known class, mapping, runtime, connection, or database",
                    "~src w::Src\n",
                    "~src w::Nope\n"),
            new Probe("m7_m2m_unknown_src_property", "M2M: a source property the class does not have",
                    true, "class w::Src has no property 'nome'",
                    "name: $src.name,",
                    "name: $src.nome,"),
            new Probe("s1_two_roots", "two root sets for one class",
                    // upstream's sentence since 2026-12-19 (the root count's own kind): lite's own words until then
                    true, "'w::Firm' is mapped by 2 set implementations and has 2 roots. There should be",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm[f1]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  *w::Firm[f2]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }"),
            new Probe("s2_property_twice", "one property mapped twice in a set",
                    true, "Duplicate mappings found for the property 'legal' in the mapping for class w::Firm: the",
                    "legal: [w::DB] FIRM.LEGAL",
                    "legal: [w::DB] FIRM.LEGAL,\n"
                        + "    legal: [w::DB] FIRM.LEGAL"),
            new Probe("s3_duplicate_set_id", "two sets with one id",
                    true, "Duplicated class mappings found with ID 'x' in mapping 'w::M'",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm[x]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::Firm[x]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }"),
            new Probe("r1_class_to_join_column", "a class-typed property mapped to a join and a column",
                    true, "property 'firm' of 'w::Person' is of the class 'w::Firm', not a data type, but it is",
                    "firm: [w::DB] @PersonFirm",
                    "firm: [w::DB] @PersonFirm | FIRM.LEGAL"),
            new Probe("r2_chain_wrong_target", "a join chain landing on a table other than the target set's",
                    true, null,
                    "Join Other(OTHER.X = OTHER2.ID)",
                    "Join Other(OTHER.X = OTHER2.ID)\n"
                        + "  Join PersonOther(PERSON.FIRM_ID = OTHER.ID)",
                    "firm: [w::DB] @PersonFirm",
                    "firm: [w::DB] @PersonOther"),
            new Probe("r3_enum_property_no_enum_mapping",
                    "an enumeration property mapped to a column with no enumeration mapping",
                    true, "Missing an EnumerationMapping for the enum property 'kind' of 'w::Person': an",
                    "kind: EnumerationMapping KM: [w::DB] PERSON.K",
                    "kind: [w::DB] PERSON.K"),
            new Probe("r4_enum_mapping_other_enumeration",
                    "an enumeration mapping of another enumeration than the property's",
                    false, null,
                    "Enum w::Kind { A, B }",
                    "Enum w::Kind { A, B }\n"
                        + "Enum w::Other { X, Y }",
                    "  w::Kind: EnumerationMapping KM { A: 'a', B: 'b' }",
                    "  w::Kind: EnumerationMapping KM { A: 'a', B: 'b' }\n"
                        + "  w::Other: EnumerationMapping OM { X: 'x', Y: 'y' }",
                    "kind: EnumerationMapping KM: [w::DB] PERSON.K",
                    "kind: EnumerationMapping OM: [w::DB] PERSON.K"),
            // refused since 2026-12-19, in upstream's words (the model's error, on every edition)
            new Probe("r5_enum_mapping_mixed_sources", "an enumeration mapping with text and integer source values",
                    true, "Only one type of source value (integer, string or an enum) is allowed for enumeration",
                    "A: 'a', B: 'b'",
                    "A: ['a', 1], B: 'b'"),
            new Probe("r7_target_set_wrong_class", "a property's target set of another class than the property's",
                    true, null,
                    "firm: [w::DB] @PersonFirm",
                    "firm[w_Person]: [w::DB] @PersonFirm"),
            new Probe("r8_second_hop_not_connected", "a second hop that does not touch the table the first lands on",
                    true, "the join 'Other' does not join the table 'FIRM', which its chain has reached",
                    "firm: [w::DB] @PersonFirm",
                    "firm: [w::DB] @PersonFirm > [w::DB] @Other"),
            new Probe("r9_terminal_column_other_table",
                    "a join's terminal column on a table the chain does not end at",
                    false, null,
                    "name: [w::DB] PERSON.NAME,",
                    "name: [w::DB] @PersonFirm | OTHER.X,"),
            new Probe("r10_column_of_other_table", "a column of a table that is not the set's, with no join",
                    false, null,
                    "name: [w::DB] PERSON.NAME,",
                    "name: [w::DB] FIRM.LEGAL,"),
            new Probe("a1_association_clean", "the clean model with an association mapping (a control)",
                    false, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::PersonFirm: Relational\n"
                        + "  {\n"
                        + "    AssociationMapping\n"
                        + "    (\n"
                        + "      firm[w_Person, w_Firm]: [w::DB] @PersonFirm,\n"
                        + "      staff[w_Firm, w_Person]: [w::DB] @PersonFirm\n"
                        + "    )\n"
                        + "  }",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K,\n"
                        + "    firm: [w::DB] @PersonFirm\n",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K\n"),
            // refused since 2026-12-20, on legend-pure's edition and lite's (MappingReferences
            // .associationChainsFromTheirTables); legend-engine's compiles it, as legend-engine does
            new Probe("a2_association_not_connected",
                    "an association mapped through a join that does not touch its source set's table",
                    true, "the join 'Other' does not join the table 'PERSON'",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::PersonFirm: Relational\n"
                        + "  {\n"
                        + "    AssociationMapping\n"
                        + "    (\n"
                        + "      firm[w_Person, w_Firm]: [w::DB] @PersonFirm,\n"
                        + "      staff[w_Firm, w_Person]: [w::DB] @PersonFirm\n"
                        + "    )\n"
                        + "  }",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K,\n"
                        + "    firm: [w::DB] @PersonFirm\n",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K\n",
                    "firm[w_Person, w_Firm]: [w::DB] @PersonFirm",
                    "firm[w_Person, w_Firm]: [w::DB] @Other"),
            new Probe("a3_association_unknown_set", "an association mapping naming a set the mapping does not have",
                    true, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::PersonFirm: Relational\n"
                        + "  {\n"
                        + "    AssociationMapping\n"
                        + "    (\n"
                        + "      firm[w_Person, w_Firm]: [w::DB] @PersonFirm,\n"
                        + "      staff[w_Firm, w_Person]: [w::DB] @PersonFirm\n"
                        + "    )\n"
                        + "  }",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K,\n"
                        + "    firm: [w::DB] @PersonFirm\n",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K\n",
                    "firm[w_Person, w_Firm]: [w::DB] @PersonFirm",
                    "firm[nope, w_Firm]: [w::DB] @PersonFirm"),
            // refused since 2026-12-19, in legend-engine's words (the model's error, on every edition)
            new Probe("a4_association_unknown_property",
                    "an association mapping of a property the association does not have",
                    true, "Can't find property 'nome' in association 'w::PersonFirm'",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::PersonFirm: Relational\n"
                        + "  {\n"
                        + "    AssociationMapping\n"
                        + "    (\n"
                        + "      firm[w_Person, w_Firm]: [w::DB] @PersonFirm,\n"
                        + "      staff[w_Firm, w_Person]: [w::DB] @PersonFirm\n"
                        + "    )\n"
                        + "  }",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K,\n"
                        + "    firm: [w::DB] @PersonFirm\n",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K\n",
                    "firm[w_Person, w_Firm]: [w::DB] @PersonFirm",
                    "nome[w_Person, w_Firm]: [w::DB] @PersonFirm"),
            new Probe("a5_association_and_class_both",
                    "a property mapped in its association mapping and in its class mapping",
                    true, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::PersonFirm: Relational\n"
                        + "  {\n"
                        + "    AssociationMapping\n"
                        + "    (\n"
                        + "      firm[w_Person, w_Firm]: [w::DB] @PersonFirm,\n"
                        + "      staff[w_Firm, w_Person]: [w::DB] @PersonFirm\n"
                        + "    )\n"
                        + "  }"),
            new Probe("a6_association_to_column", "an association property mapped to a column",
                    true, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::PersonFirm: Relational\n"
                        + "  {\n"
                        + "    AssociationMapping\n"
                        + "    (\n"
                        + "      firm[w_Person, w_Firm]: [w::DB] @PersonFirm,\n"
                        + "      staff[w_Firm, w_Person]: [w::DB] @PersonFirm\n"
                        + "    )\n"
                        + "  }",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K,\n"
                        + "    firm: [w::DB] @PersonFirm\n",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K\n",
                    "firm[w_Person, w_Firm]: [w::DB] @PersonFirm",
                    "firm[w_Person, w_Firm]: [w::DB] PERSON.FIRM_ID"),
            new Probe("a7_association_wrong_target_table",
                    "an association mapped through a join landing on a table other than its target set's",
                    true, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::PersonFirm: Relational\n"
                        + "  {\n"
                        + "    AssociationMapping\n"
                        + "    (\n"
                        + "      firm[w_Person, w_Firm]: [w::DB] @PersonFirm,\n"
                        + "      staff[w_Firm, w_Person]: [w::DB] @PersonFirm\n"
                        + "    )\n"
                        + "  }",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K,\n"
                        + "    firm: [w::DB] @PersonFirm\n",
                    "    kind: EnumerationMapping KM: [w::DB] PERSON.K\n",
                    "firm[w_Person, w_Firm]: [w::DB] @PersonFirm",
                    "firm[w_Person, w_Firm]: [w::DB] @PersonOther",
                    "Join Other(OTHER.X = OTHER2.ID)",
                    "Join Other(OTHER.X = OTHER2.ID)\n"
                        + "  Join PersonOther(PERSON.FIRM_ID = OTHER.ID)"),
            // refused since 2026-12-19, in upstream's words (the model's error, on every edition)
            new Probe("s4_no_root_two_sets", "two sets for one class and no root",
                    true, "'w::Firm' is mapped by 2 set implementations and has 0 roots. There should be",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  w::Firm[f1]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::Firm[f2]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }"),
            new Probe("s5_extends_unknown", "a set extending a set the mapping does not have",
                    true, "extends [nope] but no class mapping with set id 'nope' exists",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm[f1] extends [nope]: Relational\n"
                        + "  {\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }"),
            new Probe("s6_main_table_with_extends", "a set that extends another and writes a main table",
                    true, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm[f0]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::Firm[f1] extends [f0]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }"),
            new Probe("s7_embedded_on_primitive", "an embedded mapping on a primitive property",
                    true, "Embedded PM 'name' on 'w::Person' has non-class property type",
                    "name: [w::DB] PERSON.NAME,",
                    "name ( legal: [w::DB] PERSON.NAME ),"),
            // refused since 2026-12-19, in upstream's words (the model's error, on every edition)
            new Probe("s8_duplicate_enum_mapping_id", "two enumeration mappings with one id",
                    true, "Duplicated enumeration mappings found with ID 'KM' in mapping 'w::M'",
                    "  w::Kind: EnumerationMapping KM { A: 'a', B: 'b' }",
                    "  w::Kind: EnumerationMapping KM { A: 'a', B: 'b' }\n"
                        + "  w::Kind: EnumerationMapping KM { A: 'x', B: 'y' }"),
            new Probe("s9_m2m_property_twice", "M2M: one property mapped twice in a set",
                    false, null,
                    "    age: $src.age\n",
                    "    age: $src.age,\n"
                        + "    age: $src.age\n"),
            new Probe("f1_filter_function_alone", "a store filter that is one function call",
                    false, null,
                    "Filter Adults(PERSON.AGE >= 18)",
                    "Filter Adults(isNotEmpty(PERSON.NAME))"),
            new Probe("f2_filter_literal", "a store filter that is a literal",
                    true, "The filter 'Adults' of the database 'w::DB' is not a condition: a filter compares,",
                    "Filter Adults(PERSON.AGE >= 18)",
                    "Filter Adults(1)"),
            new Probe("f3_join_bare_column", "a join whose condition is a bare column",
                    true, "The system can only find one table in the join. Please use the '{target}' notation in",
                    "Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)",
                    "Join PersonFirm(PERSON.FIRM_ID)"),
            new Probe("f4_join_function_alone", "a join whose condition is one function call over two tables",
                    false, null,
                    "Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)",
                    "Join PersonFirm(equal(PERSON.FIRM_ID, FIRM.ID))"),
            new Probe("f5_join_self_no_target", "a join of one table with no {target}",
                    true, "The system can only find one table in the join. Please use the '{target}' notation in",
                    "Join Other(OTHER.X = OTHER2.ID)",
                    "Join Other(OTHER.X = OTHER.ID)"),
            // the audit of PR #336 (2026-12-18): how legend-pure counts a property's mappings (d), and where it
            // walks a join's chain (j)
            new Probe("d1_embedded_then_join", "a property embedded, then joined",
                    false, null,
                    "firm: [w::DB] @PersonFirm",
                    "firm ( legal: [w::DB] PERSON.NAME ),\n"
                        + "    firm: [w::DB] @PersonFirm"),
            new Probe("d2_join_then_embedded", "a property joined, then embedded",
                    false, null,
                    "firm: [w::DB] @PersonFirm",
                    "firm: [w::DB] @PersonFirm,\n"
                        + "    firm ( legal: [w::DB] PERSON.NAME )"),
            new Probe("d3_unrouted_then_routed", "a property joined to no named set, then to a named one",
                    false, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::Firm[f2]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "firm: [w::DB] @PersonFirm",
                    "firm: [w::DB] @PersonFirm,\n"
                        + "    firm[f2]: [w::DB] @PersonFirm"),
            new Probe("d4_routed_twice_one_set", "a property joined twice to one named set",
                    true, "Duplicate mappings found for the property 'firm' in the mapping for class w::Person: the",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::Firm[f2]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "firm: [w::DB] @PersonFirm",
                    "firm[f2]: [w::DB] @PersonFirm,\n"
                        + "    firm[f2]: [w::DB] @PersonFirm"),
            new Probe("d5_unrouted_then_default_id",
                    "a property joined to no named set, then to its class's default set by name",
                    true, "Duplicate mappings found for the property 'firm' in the mapping for class w::Person: the",
                    "firm: [w::DB] @PersonFirm",
                    "firm: [w::DB] @PersonFirm,\n"
                        + "    firm[w_Firm]: [w::DB] @PersonFirm"),
            new Probe("d6_routed_then_unrouted", "a property joined to a named set, then to no named one",
                    false, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::Firm[f2]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "firm: [w::DB] @PersonFirm",
                    "firm[f2]: [w::DB] @PersonFirm,\n"
                        + "    firm: [w::DB] @PersonFirm"),
            new Probe("d7_embedded_twice", "a property embedded twice",
                    true, "Duplicate mappings found for the property 'firm' in the mapping for class w::Person: the",
                    "firm: [w::DB] @PersonFirm",
                    "firm ( legal: [w::DB] PERSON.NAME ),\n"
                        + "    firm ( legal: [w::DB] PERSON.NAME )"),
            new Probe("d8_extends_routes_parents_property",
                    "a set that extends another and routes a property its parent joins",
                    false, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::Firm[f2]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Person: Relational",
                    "  *w::Person[p0]: Relational",
                    "  *w::Firm: Relational",
                    "  w::Person[p1] extends [p0]: Relational\n"
                        + "  {\n"
                        + "    firm[f2]: [w::DB] @PersonFirm\n"
                        + "  }\n"
                        + "  *w::Firm: Relational"),
            new Probe("d9_extends_own_line_twice",
                    "a set that extends another and maps one of its own properties twice",
                    true, "Duplicate mappings found for the property 'age' in the mapping for class w::Person: the",
                    "  *w::Person: Relational",
                    "  *w::Person[p0]: Relational",
                    "  *w::Firm: Relational",
                    "  w::Person[p1] extends [p0]: Relational\n"
                        + "  {\n"
                        + "    age: [w::DB] PERSON.AGE,\n"
                        + "    age: [w::DB] PERSON.AGE\n"
                        + "  }\n"
                        + "  *w::Firm: Relational"),
            new Probe("d10_extends_remaps_parents_property",
                    "a set that extends another and maps a property its parent maps",
                    false, null,
                    "  *w::Person: Relational",
                    "  *w::Person[p0]: Relational",
                    "  *w::Firm: Relational",
                    "  w::Person[p1] extends [p0]: Relational\n"
                        + "  {\n"
                        + "    age: [w::DB] PERSON.FIRM_ID\n"
                        + "  }\n"
                        + "  *w::Firm: Relational"),
            new Probe("j1_filter_chain_not_from_table",
                    "a class mapping's filter through a join that does not touch the set's table",
                    true, "the join 'Other' does not join the table 'PERSON', which its chain has reached",
                    "Filter Adults(PERSON.AGE >= 18)",
                    "Filter Adults(PERSON.AGE >= 18)\n"
                        + "  Filter Ys(OTHER2.Y > 0)",
                    "~filter [w::DB] Adults",
                    "~filter [w::DB] @Other | [w::DB] Ys"),
            new Probe("j2_function_nav_not_from_table", "a join inside a function that does not touch the set's table",
                    true, "the join 'Other' does not join the table 'PERSON', which its chain has reached",
                    "name: [w::DB] PERSON.NAME,",
                    "name: concat([w::DB] PERSON.NAME, [w::DB] @Other | OTHER2.Y),"),
            new Probe("j3_filter_chain_connected",
                    "a class mapping's filter through a join from the set's table (a control)",
                    false, null,
                    "Filter Adults(PERSON.AGE >= 18)",
                    "Filter Adults(PERSON.AGE >= 18)\n"
                        + "  Filter FirmF(FIRM.LEGAL = 'x')",
                    "~filter [w::DB] Adults",
                    "~filter [w::DB] @PersonFirm | [w::DB] FirmF"),
            new Probe("j4_function_nav_connected", "a join inside a function from the set's table (a control)",
                    false, null,
                    "name: [w::DB] PERSON.NAME,",
                    "name: concat([w::DB] PERSON.NAME, [w::DB] @PersonFirm | FIRM.LEGAL),"),
            new Probe("j5_function_nav_second_hop_not_connected",
                    "a chain inside a function whose second hop does not touch the table the first lands on",
                    true, "the join 'Other' does not join the table 'FIRM', which its chain has reached",
                    "name: [w::DB] PERSON.NAME,",
                    "name: concat([w::DB] PERSON.NAME, [w::DB] @PersonFirm > [w::DB] @Other | OTHER2.Y),"),
            // the second audit of PR #336 (2026-12-18): two shapes of the same rules lite does not check yet, and
            // one it was thought to miss and does not
            new Probe("k1_routed_join_not_from_table",
                    "a property routed to a named set through a join that does not touch the set's table",
                    true, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::Firm[f2]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "firm: [w::DB] @PersonFirm",
                    "firm[f2]: [w::DB] @Other"),
            new Probe("k2_routed_join_connected",
                    "a property routed to a named set through a join from the set's table (a control)",
                    false, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::Firm[f2]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "firm: [w::DB] @PersonFirm",
                    "firm[f2]: [w::DB] @PersonFirm"),
            new Probe("d11_embedded_with_id_then_join_same_id",
                    "a property embedded under a written id, then joined to that id",
                    true, null,
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "  *w::Firm: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }\n"
                        + "  w::Firm[f2]: Relational\n"
                        + "  {\n"
                        + "    ~mainTable [w::DB] FIRM\n"
                        + "    legal: [w::DB] FIRM.LEGAL\n"
                        + "  }",
                    "firm: [w::DB] @PersonFirm",
                    "firm[f2] ( legal: [w::DB] PERSON.NAME ),\n"
                        + "    firm[f2]: [w::DB] @PersonFirm"),
            new Probe("d12_local_property_twice", "a local property mapped twice",
                    false, null,
                    "firm: [w::DB] @PersonFirm",
                    "firm: [w::DB] @PersonFirm,\n"
                        + "    +loc: String[0..1]: [w::DB] PERSON.NAME,\n"
                        + "    +loc: String[0..1]: [w::DB] PERSON.NAME"),
            new Probe("d13_local_property_once", "a local property mapped once (a control)",
                    false, null,
                    "firm: [w::DB] @PersonFirm",
                    "firm: [w::DB] @PersonFirm,\n"
                        + "    +loc: String[0..1]: [w::DB] PERSON.NAME"),
            // a ~groupBy key's chain is one legend-pure's validator does not walk: both upstreams compile it
            new Probe("g1_groupby_nav_not_from_table",
                    "a ~groupBy key through a join that does not touch the set's table",
                    false, null,
                    "    ~mainTable [w::DB] PERSON\n",
                    "    ~groupBy([w::DB] @Other | OTHER2.Y)\n"
                        + "    ~mainTable [w::DB] PERSON\n"),
            new Probe("g2_groupby_nav_connected", "a ~groupBy key through a join from the set's table (a control)",
                    false, null,
                    "    ~mainTable [w::DB] PERSON\n",
                    "    ~groupBy([w::DB] @PersonFirm | FIRM.LEGAL)\n"
                        + "    ~mainTable [w::DB] PERSON\n",
                    "    name: [w::DB] PERSON.NAME,\n"
                        + "    age: [w::DB] PERSON.AGE,\n"
                        + "    born: [w::DB] PERSON.BORN,\n"
                        + "    kind: EnumerationMapping KM: [w::DB] PERSON.K,\n",
                    "    name: max([w::DB] PERSON.NAME),\n"),
            new Probe("u0_unsupported", "a line lite does not write yet (a control)",
                    false, null,
                    "    age: [w::DB] PERSON.AGE,\n",
                    "    age: length(chr([w::DB] PERSON.AGE)),\n"),
            new Probe("u1_beside_unsupported", "a line of another type than its property, beside one lite does not write yet",
                    false, null,
                    "    age: [w::DB] PERSON.AGE,\n    born: [w::DB] PERSON.BORN,\n",
                    "    age: length(chr([w::DB] PERSON.AGE)),\n    born: [w::DB] PERSON.NAME,\n"),
            new Probe("g3_groupby_line_not_grouped", "a line of a ~groupBy set that is neither a key nor an aggregate",
                    false, null,
                    "    ~mainTable [w::DB] PERSON\n",
                    "    ~groupBy([w::DB] @PersonFirm | FIRM.LEGAL)\n"
                        + "    ~mainTable [w::DB] PERSON\n"),
            // a bare Boolean column is no condition either: legend-pure's grammar and legend-engine's compiler both
            // refuse it (until 2026-12-18 lite typed the filter and compiled this one, the column being a Boolean)
            new Probe("b1_filter_boolean_column", "a store filter that is a bare Boolean column",
                    true, "The filter 'Adults' of the database 'w::DB' is not a condition: a filter compares,",
                    "FIRM_ID INTEGER)",
                    "FIRM_ID INTEGER, ACTIVE BIT)",
                    "Filter Adults(PERSON.AGE >= 18)",
                    "Filter Adults(PERSON.ACTIVE)"),
            new Probe("b2_join_boolean_column", "a join whose condition is a bare Boolean column",
                    true, "The system can only find one table in the join. Please use the '{target}' notation in",
                    "FIRM_ID INTEGER)",
                    "FIRM_ID INTEGER, ACTIVE BIT)",
                    "Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)",
                    "Join PersonFirm(PERSON.ACTIVE)"));

    /** Where lite compiles what legend-pure refuses, as it did before the amendment: the rest of legend-pure's
     *  structure rules, to be settled as fidelity (the plan's step 3), each answer that moves brought to the user. A
     *  probe leaves this list when lite refuses it. */
    static final Set<String> LOOSER_THAN_PURE = Set.of(
            "r2_chain_wrong_target",
            "r7_target_set_wrong_class",
            // a2_association_not_connected left 2026-12-20: an association line's chain from its source set's table
            "a3_association_unknown_set",
            "a5_association_and_class_both",
            "a6_association_to_column",
            "a7_association_wrong_target_table",
            "s6_main_table_with_extends",
            // found by the second audit of PR #336: the join rule on a property routed to a named set, and an
            // embedded mapping's written id in the count of a property's mappings
            "k1_routed_join_not_from_table",
            "d11_embedded_with_id_then_join_same_id");

    /** What lite's edition's check refuses besides: the types of a relational mapping, which neither upstream
     *  compiler checks (each compiles the probe). By probe, the typer's words. */
    static final java.util.Map<String, String> LITES_TYPES = java.util.Map.of(
            "t1_varchar_to_date", "property 'born' of 'w::Person': expected StrictDate, got String",
            "t3_multiplicity", "property 'nicks' of 'w::Person' declares multiplicity",
            "t6_formula_wrong_type", "property 'name' of 'w::Person': expected String, got Integer",
            "t7_formula_unknown_fn", "unknown function 'noSuchFn'",
            "t9_join_unknown_fn", "unknown function 'noSuchFn'",
            "t10b_filter_unknown_fn", "unknown function 'noSuchFn'",
            "r4_enum_mapping_other_enumeration", "property 'kind' of 'w::Person': expected w::Kind, got w::Other",
            "r10_column_of_other_table", "relation has no column 'LEGAL'",
            "g3_groupby_line_not_grouped", "relation has no column 'name'",
            "u1_beside_unsupported", "property 'born' of 'w::Person': expected StrictDate, got String");

    /** Lite's own compile check: its edition's. */
    private static List<String> compileRoute(String model) {
        return compileRoute(model, Edition.LITE);
    }

    static List<String> compileRoute(String model, Edition edition) {
        return Compiler.compileFailures(model, edition).stream().map(e -> String.valueOf(e.getMessage())).toList();
    }

    @Test
    @DisplayName("the clean model compiles")
    void theCleanModelCompiles() {
        assertEquals(List.of(), compileRoute(MODEL));
    }

    /** The words {@code edition}'s check refuses {@code probe} in, or null where it compiles it: its names and
     *  structure in legend-pure's and lite's, the types besides in lite's. */
    static @com.legend.base.Nullable String expected(Probe probe, boolean types) {
        return probe.liteRefusal() != null ? probe.liteRefusal() : types ? LITES_TYPES.get(probe.id()) : null;
    }

    /** Each probe {@code edition}'s check does not answer as {@code expected} says: none, where it does. */
    static List<String> verdicts(Edition edition, java.util.function.Function<Probe, String> expected) {
        List<String> wrong = new ArrayList<>();
        for (Probe probe : PROBES) {
            List<String> failures = compileRoute(probe.model(), edition);
            String words = expected.apply(probe);
            if (words == null) {
                if (!failures.isEmpty()) {
                    wrong.add(probe.id() + " (" + probe.mistake() + ") should compile: " + failures);
                }
            } else if (failures.size() != 1 || !failures.get(0).contains(words)) {
                wrong.add(probe.id() + " (" + probe.mistake() + ") should be refused with \"" + words + "\": "
                        + failures);
            }
        }
        return wrong;
    }

    @Test
    @DisplayName("each mistake: lite's own check's verdict, and its words where it refuses")
    void eachMistakeHasItsVerdict() {
        assertEquals(List.of(), verdicts(Edition.LITE, probe -> expected(probe, true)));
    }

    @Test
    @DisplayName("lite's check refuses what legend-pure refuses, but the named gaps, and the types besides")
    void theVerdictIsLegendPuresAndTheTypesBesides() {
        Set<String> looser = new TreeSet<>();
        Set<String> stricter = new TreeSet<>();
        for (Probe probe : PROBES) {
            boolean lite = expected(probe, true) != null;
            if (probe.pureRefuses() && !lite) {
                looser.add(probe.id());
            } else if (!probe.pureRefuses() && lite) {
                stricter.add(probe.id());
            }
        }
        assertEquals(new TreeSet<>(LOOSER_THAN_PURE), looser);
        assertEquals(new TreeSet<>(LITES_TYPES.keySet()), stricter);
    }

    static Probe probe(String id) {
        return PROBES.stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow();
    }

    /** Plans a query projecting {@code columns} of every person. */
    private static void plan(PureModelContext ctx, String columns) {
        Compiler.query(ctx, "|w::Person.all()->project(~[" + columns + "])->from(w::M, w::RT)").plan("w::RT");
    }

    private static String refusal(PureModelContext ctx, String columns) {
        return String.valueOf(assertThrows(RuntimeException.class, () -> plan(ctx, columns), columns).getMessage());
    }

    @Test
    @DisplayName("lite's check tells a mapping's structure refusal and its other class mappings' types")
    void aStructureRefusalHidesNoOtherClassMappingsError() {
        // two mistakes in one mapping: a property mapped twice on the firm (a structure rule), a formula of the
        // wrong type on the person (lite's typing, which main reports). The refused class mapping's functions are
        // not typed besides; every other class mapping's are (the fourth audit of PR #336, S1: the whole mapping's
        // were skipped)
        String person = "name: [w::DB] PERSON.NAME,";
        String model = probe("s2_property_twice").model();
        assertTrue(model.contains(person), "the probe's line for name");
        List<String> failures = compileRoute(model.replace(person, "name: plus([w::DB] PERSON.AGE, 1),"));
        assertEquals(2, failures.size(), String.valueOf(failures));
        assertTrue(failures.stream().anyMatch(f -> f.contains("Duplicate mappings found for the property 'legal'")),
                String.valueOf(failures));
        assertTrue(failures.stream().anyMatch(f -> f.contains(
                "property 'name' of 'w::Person': expected String, got Integer")), String.valueOf(failures));
    }

    @Test
    @DisplayName("what the typer refuses in a relational set lands on its property, when a query first reads it")
    void aRelationalRefusalLandsOnItsPropertyAtFirstUse() {
        // each: the mistake (legend-pure compiles every one), a query reading the property, and its refusal, the
        // typer's words as the compile route said them until 2026-12-18; a query not reading the property answers
        String[][] cases = {
            {"t1_varchar_to_date", "born: p|$p.born", "property 'born' of 'w::Person': expected StrictDate, got String"},
            {"t3_multiplicity", "nicks: p|$p.nicks", "property 'nicks' of 'w::Person' declares multiplicity"},
            {"t6_formula_wrong_type", "name: p|$p.name", "property 'name' of 'w::Person': expected String, got Integer"},
            {"r10_column_of_other_table", "name: p|$p.name", "relation has no column 'LEGAL'"},
            {"r4_enum_mapping_other_enumeration", "kind: p|$p.kind",
                "property 'kind' of 'w::Person': expected w::Kind, got w::Other"},
        };
        for (String[] c : cases) {
            String model = probe(c[0]).model();
            // lite's own check says so when it compiles the model; a query on a model no check compiled is told
            // the same where it reads the property
            assertTrue(compileRoute(model).get(0).contains(c[2]), c[0]);
            PureModelContext ctx = (PureModelContext) Compiler.compileModel(model);
            plan(ctx, "age: p|$p.age");
            String refusal = refusal(ctx, c[1]);
            assertTrue(refusal.contains(c[2]), c[0] + " -> " + refusal);
        }
    }

    @Test
    @DisplayName("a function lite does not know, in the relational language, is refused as not supported at first use")
    void anUnknownFunctionIsRefusedAsNotSupportedAtFirstUse() {
        // in a formula: on its property
        String formula = probe("t7_formula_unknown_fn").model();
        assertTrue(compileRoute(formula).get(0).contains("unknown function 'noSuchFn'"));
        PureModelContext ctx = (PureModelContext) Compiler.compileModel(formula);
        plan(ctx, "age: p|$p.age");
        String refusal = refusal(ctx, "name: p|$p.name");
        assertTrue(refusal.contains("property 'name' of 'w::Person' is not supported") && refusal.contains("noSuchFn"),
                refusal);
        // in a join's condition or a filter's: where a query reads the set, whose function writes its joins and
        // its filter when it is built -- every query on the set, the one that does not navigate the join included
        for (String id : List.of("t9_join_unknown_fn", "t10b_filter_unknown_fn")) {
            String model = probe(id).model();
            assertTrue(compileRoute(model).get(0).contains("unknown function 'noSuchFn'"), id);
            PureModelContext built = (PureModelContext) Compiler.compileModel(model);
            refusal = refusal(built, "age: p|$p.age");
            assertTrue(refusal.contains("the class mapping 'w::Person' of w::M is not supported")
                    && refusal.contains("unknown function 'noSuchFn'"), id + " -> " + refusal);
        }
    }

    /** The clean model with {@code w::Person} mapped by a union of two sets over the one table, the second set's
     *  text changed ({@code old} to {@code replacement}). */
    private static String unionOfTwo(String model, String old, String replacement) {
        int from = model.indexOf("  *w::Person: Relational");
        int to = model.indexOf("  *w::Firm: Relational");
        String set = model.substring(from, to);
        assertTrue(set.contains(old), "the set has no " + old);
        return model.substring(0, from)
                + "  *w::Person: Operation { meta::pure::router::operations::"
                + "union_OperationSetImplementation_1__SetImplementation_MANY_(p1, p2) }\n"
                + set.replace("*w::Person: Relational", "w::Person[p1]: Relational")
                + set.replace("*w::Person: Relational", "w::Person[p2]: Relational").replace(old, replacement)
                + model.substring(to);
    }

    @Test
    @DisplayName("in a union, a member's refusal is the class's: every query on it is refused, none answers without it")
    void aUnionMembersRefusalRefusesEveryQueryOnTheClass() {
        // the third audit of PR #336 (2026-12-18). A union reads each member's every property to align them, so a
        // member's refused property, or its refused join, refuses every query on the class: louder than a set's own
        // (a query not reading the property answers there), and never an answer with the member's value missing
        PureModelContext clean = (PureModelContext) Compiler.compileModel(unionOfTwo(MODEL, "age:", "age:"));
        plan(clean, "age: p|$p.age, legal: p|$p.firm.legal");
        String twoJoins = MODEL.replace("Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)",
                "Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)\n  Join PersonFirm2(noSuchFn(PERSON.FIRM_ID) = FIRM.ID)");
        String[][] cases = {
            {unionOfTwo(MODEL, "name: [w::DB] PERSON.NAME,", "name: noSuchFn([w::DB] PERSON.NAME),"), "noSuchFn"},
            {unionOfTwo(MODEL, "name: [w::DB] PERSON.NAME,", "name: plus([w::DB] PERSON.AGE, 1),"),
                "expected String, got Integer"},
            {unionOfTwo(twoJoins, "firm: [w::DB] @PersonFirm", "firm: [w::DB] @PersonFirm2"), "noSuchFn"},
        };
        for (String[] c : cases) {
            assertTrue(String.join(" | ", compileRoute(c[0])).contains(c[1]), c[1]);
            PureModelContext ctx = (PureModelContext) Compiler.compileModel(c[0]);
            for (String columns : List.of("age: p|$p.age", "name: p|$p.name", "legal: p|$p.firm.legal")) {
                String refusal = refusal(ctx, columns);
                assertTrue(refusal.contains(c[1]), columns + " -> " + refusal);
            }
        }
    }

    @Test
    @DisplayName("a refused property read in a filter, or through a navigation in one, is refused in the same words")
    void aRefusedPropertyIsRefusedWhereverAQueryReadsIt() {
        // the audit of PR #336 (2026-12-18): read inside an exists over a navigation, the refusal was the
        // resolver's own gap message, printing the marker. Each: the firm's formula, and its refusal
        String[][] cases = {
            {"legal: plus([w::DB] FIRM.ID, 1)", "property 'legal' of 'w::Firm': expected String, got Integer"},
            {"legal: noSuchFn([w::DB] FIRM.LEGAL)", "property 'legal' of 'w::Firm' is not supported"},
        };
        for (String[] c : cases) {
            String model = MODEL.replace("legal: [w::DB] FIRM.LEGAL", c[0]);
            assertEquals(1, compileRoute(model).size(), c[0]);
            PureModelContext ctx = (PureModelContext) Compiler.compileModel(model);
            plan(ctx, "age: p|$p.age");
            for (String query : List.of(
                    "|w::Firm.all()->filter(f|$f.legal == 'x')->project(~[legal: f|$f.legal])->from(w::M, w::RT)",
                    "|w::Person.all()->filter(p|$p.firm.legal == 'x')->project(~[age: p|$p.age])->from(w::M, w::RT)",
                    "|w::Person.all()->filter(p|$p.firm->exists(f|$f.legal == 'x'))->project(~[age: p|$p.age])"
                        + "->from(w::M, w::RT)")) {
                String refusal = String.valueOf(assertThrows(RuntimeException.class,
                        () -> Compiler.query(ctx, query).plan("w::RT"), query).getMessage());
                assertTrue(refusal.contains(c[1]), c[0] + ": " + query + " -> " + refusal);
            }
        }
    }

    /** A property of a class read out of one value through a Binding (legend-engine's transformer; legend-pure's
     *  grammar has no such line, so there is no verdict of its to follow). */
    static final String BINDING_MODEL = """
            ###Pure
            Class b::Person { name: String[1]; profile: b::Profile[0..1]; }
            Class b::Profile { sector: String[0..1]; }
            Class b::Firm { legal: String[0..1]; }

            ###Relational
            Database b::DB
            (
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(200), PROFILE_JSON VARCHAR(1000), FIRM_ID INTEGER)
              Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(200), PROFILE_JSON VARCHAR(1000))
              Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)
            )

            ###ExternalFormat
            Binding b::ProfileBinding
            {
              contentType: 'application/json';
              modelIncludes: [ b::Profile ];
            }

            ###Mapping
            Mapping b::M
            (
              *b::Person: Relational
              {
                ~mainTable [b::DB] PERSON
                name: [b::DB] PERSON.NAME,
                profile: Binding b::ProfileBinding : [b::DB] PERSON.PROFILE_JSON
              }
            )

            ###Connection
            RelationalDatabaseConnection b::Conn { store: b::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }

            ###Runtime
            Runtime b::RT { mappings: [b::M]; connections: [ b::DB: [ c0: b::Conn ] ]; }
            """;

    @Test
    @DisplayName("a property of a class read through a Binding is no shape error, and a query reads it")
    void aPropertyReadThroughABindingIsNoShapeError() {
        // legend-engine compiles both (the probes c4 and c5 of the record); the rule that a class is mapped by a
        // join says nothing of a value a Binding reads
        for (String value : List.of("[b::DB] PERSON.PROFILE_JSON", "[b::DB] @PersonFirm | FIRM.PROFILE_JSON")) {
            String model = BINDING_MODEL.replace("[b::DB] PERSON.PROFILE_JSON\n", value + "\n");
            assertEquals(List.of(), compileRoute(model), value);
            PureModelContext ctx = (PureModelContext) Compiler.compileModel(model);
            for (String query : List.of("|b::Person.all()->project(~[name: p|$p.name])->from(b::M, b::RT)",
                    "|b::Person.all()->project(~[sector: p|$p.profile.sector])->from(b::M, b::RT)")) {
                Compiler.query(ctx, query).plan("b::RT");
            }
        }
        // a Binding of a format lite does not read: the model compiles, and a query that reads it is refused
        String xml = BINDING_MODEL.replace("application/json", "application/xml");
        assertEquals(List.of(), compileRoute(xml));
        PureModelContext ctx = (PureModelContext) Compiler.compileModel(xml);
        String refusal = String.valueOf(assertThrows(RuntimeException.class, () -> Compiler.query(ctx,
                "|b::Person.all()->project(~[sector: p|$p.profile.sector])->from(b::M, b::RT)").plan("b::RT"))
                .getMessage());
        assertTrue(refusal.contains("property 'profile' of class 'b::Person' is not mapped in mapping 'b::M'"), refusal);
        // the same line with no Binding is the shape error it was
        List<String> plain = compileRoute(BINDING_MODEL.replace("Binding b::ProfileBinding : ", ""));
        assertEquals(1, plain.size());
        assertTrue(plain.get(0).contains("property 'profile' of 'b::Person' is of the class 'b::Profile', not a data"
                + " type, but its mapping is not a join"), plain.get(0));
    }

    /** The binding model's person mapped by a relation function (legend-engine's TestRelationalCompilationFromGrammar
     *  #testValidRelationFunctionMappingWithBinding has the shape). */
    static final String RELATION_BINDING_MODEL = BINDING_MODEL
            // a relation function's line holds its property's multiplicity (legend-engine's MappingValidator)
            .replace("NAME VARCHAR(200), PROFILE_JSON", "NAME VARCHAR(200) NOT NULL, PROFILE_JSON")
            .replace("###Mapping\n", "###Pure\nfunction b::people(): meta::pure::metamodel::relation::Relation<Any>[1]\n"
                    + "{\n  #>{b::DB.PERSON}#\n}\n\n###Mapping\n")
            .replace("  *b::Person: Relational\n  {\n    ~mainTable [b::DB] PERSON\n    name: [b::DB] PERSON.NAME,\n"
                    + "    profile: Binding b::ProfileBinding : [b::DB] PERSON.PROFILE_JSON\n  }",
                    "  *b::Person: Relation\n  {\n    ~func b::people():Relation<Any>[1]\n    name: NAME,\n"
                    + "    profile: Binding b::ProfileBinding : PROFILE_JSON\n  }");

    @Test
    @DisplayName("a relation function's line read through a Binding holds legend-engine's rule and is never typed")
    void aRelationFunctionLineReadThroughABindingHoldsLegendEnginesRule() {
        // legend-engine's PropertyMappingBuilder: the property is of a class the binding's model unit holds; its
        // MappingValidator types no column a transformer converts
        assertTrue(RELATION_BINDING_MODEL.contains("~func b::people()"), "the relation function's set is written");
        assertEquals(List.of(), compileRoute(RELATION_BINDING_MODEL));
        PureModelContext ctx = (PureModelContext) Compiler.compileModel(RELATION_BINDING_MODEL);
        Compiler.query(ctx, "|b::Person.all()->project(~[name: p|$p.name])->from(b::M, b::RT)").plan("b::RT");
        Compiler.query(ctx, "|b::Person.all()->project(~[sector: p|$p.profile.sector])->from(b::M, b::RT)")
                .plan("b::RT");
        // the binding's model unit holds no Profile: legend-engine's sentence
        List<String> outside = compileRoute(RELATION_BINDING_MODEL.replace("modelIncludes: [ b::Profile ]",
                "modelIncludes: [ b::Firm ]"));
        assertEquals(List.of("Class: b::Profile should be included in modelUnit for binding: b::ProfileBinding"),
                outside.stream().map(m -> m.substring(m.indexOf("Class: "))).toList());
        // a data type read through a Binding: legend-engine's sentence
        List<String> primitive = compileRoute(RELATION_BINDING_MODEL.replace("name: NAME",
                "name: Binding b::ProfileBinding : NAME"));
        assertEquals(1, primitive.size(), primitive.toString());
        assertTrue(primitive.get(0).contains("Binding transformer can be used with complex properties only. Property"
                + " 'name' return type is 'String'"), primitive.get(0));
        // a Binding the model lacks: legend-engine's sentence (testRelationFunctionMappingWithInvalidBinding), on a
        // relational line too
        for (String model : List.of(RELATION_BINDING_MODEL, BINDING_MODEL)) {
            List<String> missing = compileRoute(model.replace("profile: Binding b::ProfileBinding",
                    "profile: Binding b::NoSuchBinding"));
            assertEquals(1, missing.size(), missing.toString());
            assertTrue(missing.get(0).contains("Can't find the packageable element 'b::NoSuchBinding'"),
                    missing.get(0));
            // an element that is no Binding: legend-engine fails both lines, a relational line's in these words
            // (HelperExternalFormat.getBinding), a relation function's with none (PR #407's second audit, S-a)
            List<String> notABinding = compileRoute(model.replace("profile: Binding b::ProfileBinding",
                    "profile: Binding b::Profile"));
            assertEquals(1, notABinding.size(), notABinding.toString());
            assertTrue(notABinding.get(0).contains("Can't find (external format) Binding 'b::Profile'"),
                    notABinding.get(0));
        }
        // the line's column the relation lacks (testRelationFunctionMappingWithInvalidBindingColumn): the line's own
        // read is typed, as no other program reads it
        List<String> column = compileRoute(RELATION_BINDING_MODEL.replace(": PROFILE_JSON", ": NO_SUCH_JSON"));
        assertEquals(1, column.size(), column.toString());
        assertTrue(column.get(0).contains("NO_SUCH_JSON"), column.get(0));
    }

    /** A line that a set has for itself alone names a column of its function's as any other does, read or not. */
    @Test
    void aRelationFunctionsLineOfItsOwnNamesAColumnOfIt() {
        String own = RELATION_BINDING_MODEL.replace("name: NAME,", "name: NAME, +key: String[1]: NAME,");
        assertEquals(List.of(), compileRoute(own));
        List<String> missing = compileRoute(own.replace("[1]: NAME", "[1]: NOPE"));
        assertEquals(1, missing.size(), missing.toString());
        assertTrue(missing.get(0).contains("relation has no column 'NOPE'"), missing.get(0));
    }
}
