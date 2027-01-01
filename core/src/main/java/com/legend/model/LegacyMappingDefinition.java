package com.legend.model;

import java.util.List;
import java.util.Objects;

/**
 * The <strong>legacy</strong> Pure {@code Mapping} surface tree &mdash; a
 * faithful parse of the declarative mapping DSL ({@code ~mainTable},
 * {@code prop: [db]T.COL}, {@code @Join}, &hellip;). This is a Phase-B record
 * with a <strong>B&rarr;E lifetime only</strong>: the parser produces it,
 * {@code MappingNormalizer} (Phase E) is its sole consumer, and it never
 * appears in a {@link com.legend.model.NormalizedModel}. After Phase E
 * the canonical {@link MappingDefinition} binding table carries the mapping
 * forward (docs/CLEAN_SHEET_INVERSION.md §1.5.1).
 *
 * <p>The legacy grammar diverges from the canonical form <em>wholesale</em> (a
 * different body language, not a sugared spelling of bindings), so it gets its
 * own element record rather than a member-level variant &mdash; CSI-6.
 *
 * <p>Pure syntax:
 * <pre>
 *   Mapping package::MappingName
 *   (
 *     include other::BaseMapping [origStore -&gt; newStore]
 *
 *     *model::Person[setId] extends [parentSetId]: Relational
 *     {
 *       ~mainTable [db::DB] PERSON
 *       ~filter [db::DB] ActivePersonFilter
 *       ~distinct
 *       ~groupBy(PERSON.DEPT_ID)
 *       ~primaryKey(PERSON.ID)
 *       firstName: PERSON.FIRST_NAME,
 *       lastName:  EnumerationMapping NameStyle : PERSON.LAST_NAME,
 *       firm:      [db::DB] @Person_Firm,
 *       address:   [db::DB] @Person_Address &gt; @Address_City | CITY.NAME,
 *       fullName:  concat(PERSON.FIRST_NAME, ' ', PERSON.LAST_NAME)
 *     }
 *   )
 * </pre>
 *
 * @param qualifiedName        fully-qualified mapping name
 * @param includes             other mappings included, with optional store substitutions
 * @param classMappings        per-class mappings ({@link ClassMapping.Relational},
 *                             {@link ClassMapping.Pure})
 * @param associationMappings  per-association mappings ({@link AssociationMapping.Relational})
 * @param enumerationMappings  per-enumeration mappings; each translates source
 *                             values to enum members
 * @param writtenSets          the head of EVERY class mapping the mapping writes, in the order written: what
 *                             the rules about a mapping's sets read (how many sets a class has, how many roots,
 *                             which ids exist, and that none is taken twice). {@code classMappings} is the
 *                             model's working list, which is not
 *                             that list: the reader skips sets (a merge Operation, another store's class mapping, a
 *                             relational set that names no database) and lite adds its own (a JSON source's)
 */
public record LegacyMappingDefinition(
        String qualifiedName,
        List<MappingInclude> includes,
        List<ClassMapping> classMappings,
        List<AssociationMapping> associationMappings,
        List<EnumerationMapping> enumerationMappings,
        List<WrittenSet> writtenSets,
        MappingTests tests)
        implements PackageableElement {

    /** A mapping as it writes its sets, with no test. */
    public LegacyMappingDefinition(String qualifiedName, List<MappingInclude> includes, List<ClassMapping> classMappings,
            List<AssociationMapping> associationMappings, List<EnumerationMapping> enumerationMappings,
            List<WrittenSet> writtenSets) {
        this(qualifiedName, includes, classMappings, associationMappings, enumerationMappings, writtenSets,
                MappingTests.NONE);
    }

    /**
     * A mapping's tests: what the model's checks read of them, legend-engine's rules
     * (MappingCompilerExtension's third pass at the pin: a legacy test's query and object input data, the test
     * suites' ids, tests and assertions, each suite's query), each query's names resolved (phase D).
     */
    public record MappingTests(List<com.legend.protocol.Protocol.PMappingTestSuite> suites,
            List<com.legend.protocol.Protocol.PLegacyMappingTest> legacy) {
        public static final MappingTests NONE = new MappingTests(List.of(), List.of());

        public MappingTests {
            suites = List.copyOf(suites);
            legacy = List.copyOf(legacy);
        }
    }

    /**
     * The head of one class mapping as the mapping writes it, whether the model keeps the set or not: to both upstream
     * compilers it is a set of its class (2026-12-19: the root of a class mapped by a merge Operation is that
     * operation's set, and an XStore line may name a ServiceStore set by its id).
     *
     * @param className the class it maps
     * @param setId     its id as the reader holds it: the one written, or null where it writes none (an
     *                  AggregationAware set's is the default the reader derives, written or not)
     * @param root      whether it is starred
     */
    public record WrittenSet(String className, @com.legend.base.Nullable String setId, boolean root) {
        public WrittenSet {
            Objects.requireNonNull(className, "Class name cannot be null");
        }

        /** Its effective id: the one written, else its class's default ({@link SetId#of(String, String)}). */
        public String id() {
            return SetId.of(setId, className);
        }
    }

    public LegacyMappingDefinition {
        Objects.requireNonNull(qualifiedName, "Qualified name cannot be null");
        includes = includes == null ? List.of() : List.copyOf(includes);
        classMappings = classMappings == null ? List.of() : List.copyOf(classMappings);
        associationMappings = associationMappings == null ? List.of() : List.copyOf(associationMappings);
        enumerationMappings = enumerationMappings == null ? List.of() : List.copyOf(enumerationMappings);
        writtenSets = List.copyOf(Objects.requireNonNull(writtenSets, "Written sets cannot be null"));
    }

    /** A mapping built by hand (a test's, a rewrite's): every set it holds is a set it writes. */
    public LegacyMappingDefinition(String qualifiedName, List<MappingInclude> includes,
            List<ClassMapping> classMappings, List<AssociationMapping> associationMappings,
            List<EnumerationMapping> enumerationMappings) {
        this(qualifiedName, includes, classMappings, associationMappings, enumerationMappings,
                classMappings == null ? List.of() : classMappings.stream()
                        .map(cm -> new WrittenSet(cm.className(), cm.setId(), cm.root())).toList());
    }

    /**
     * Return a copy of this mapping with {@code classMappings}
     * replaced. Used by {@code MappingNormalizer} prepasses (extends-flatten, multi-hop
     * association injection). All callers are B&rarr;E (resolution-time)
     * manipulation of the legacy surface.
     */
    public LegacyMappingDefinition withClassMappings(List<ClassMapping> newClassMappings) {
        Objects.requireNonNull(newClassMappings, "classMappings");
        return new LegacyMappingDefinition(
                qualifiedName, includes, List.copyOf(newClassMappings),
                associationMappings, enumerationMappings, writtenSets, tests);
    }



    /**
     * A db-qualified table reference: {@code [database::name] TABLE_NAME}.
     * Used for class-mapping main tables and other relational anchors. Both
     * fields are required; bare-table references inside mapping context are
     * rejected by the parser (engine parity: mappings always specify the
     * source database).
     *
     * @param database  fully-qualified database name (from the {@code [..]} bracket)
     * @param table     table name
     */
    public record TableReference(String database, String table) {
        public TableReference {
            Objects.requireNonNull(database, "Database cannot be null");
            Objects.requireNonNull(table, "Table cannot be null");
        }
    }
}
