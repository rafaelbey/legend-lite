package com.legend.error;

/**
 * THE KIND OF A COMPILE ERROR, AND ITS SENTENCE (phase D's D1.6, W7 of docs/records/d-plan-2026-11-16.md, 2026-11-16):
 * a compile error the user's model or query causes, named by its kind and its operands (the names the error is about:
 * an element's, a type's, a count). ONE CATALOG, its words upstream's (the user's ruling of 2026-11-21 ~02:40,
 * replacing Q6 of 2026-11-10's "the product's own wording"): a kind's sentence is legend-pure's or legend-engine's,
 * byte for byte, wherever upstream has one -- the product and every audience say it; lite's own words only for a kind
 * upstream has none for (the S170 window frame). Each sentence is a format over the operands, positional
 * ({@code %1$s}, ...); an operand upstream's sentence does not print stays a fact of the record.
 */
public enum CompileKind implements ErrorCode {
    /** An element the text names that the model does not have: its kind's noun and its name. */
    MISSING("Can't find %1$s '%2$s'", Raised.COMPILING),
    /** A profile the text names that the model does not have. */
    MISSING_PROFILE("Can't find the profile '%1$s'", Raised.COMPILING),
    /** A stereotype or a tag a profile does not define: the member's noun, its name, the profile. */
    MISSING_PROFILE_MEMBER("Can't find %1$s '%2$s' in profile '%3$s'", Raised.COMPILING),
    /** A class mapping a union names that its mapping does not have: the set id, the mapping. */
    MISSING_CLASS_MAPPING("Can't find class mapping '%1$s' in mapping '%2$s'", Raised.COMPILING),
    /** A class mapping whose properties read several tables and names none as its main one: the class's name, the
     *  tables (legend-pure's RelationalInstanceSetImplementationProcessor, {@code cls._name()}; the BE audit 2's S2,
     *  2026-11-21: until then the class's path). */
    MAIN_TABLE_UNNAMED("Can't find the main table for class '%1$s'. Please specify a main table using the"
            + " ~mainTable directive.", Raised.COMPILING),
    /** A class mapping whose properties read tables of several databases: the class's name, the databases (legend-pure's
     *  RelationalInstanceSetImplementationProcessor; the BE audit 2's S2, 2026-11-21: until then lite's own prose,
     *  "Inconsistent database definitions for the mapping of class"). */
    MAIN_TABLE_DATABASES_INCONSISTENT("Can't find the main table for class '%1$s'. Inconsistent database definitions"
            + " for the mapping", Raised.COMPILING),
    /** An association declaring another number of properties than two: the association's path (legend-engine's
     *  AssociationCompilerExtension, its first pass; raised where the element is read into the model, which holds an
     *  association as its two ends). */
    ASSOCIATION_PROPERTIES("Expected 2 properties for an association '%1$s'", Raised.COMPILING),
    /** An association one of whose ends is Any: the association (legend-engine's AssociationCompilerExtension at the
     *  pin; legend-pure refuses it too, by its rule of repositories). */
    ASSOCIATION_TO_ANY("Associations to Any are not allowed. Found in '%1$s'", Raised.COMPILING),
    /** A class extending a type that is not a class: the class's name, the supertype. */
    INVALID_SUPERTYPE("Invalid supertype: '%1$s' cannot extend '%2$s' as it is not a class.", Raised.COMPILING),
    /** A generic type given another number of arguments than it declares: the arguments' kind (type, multiplicity),
     *  the number given, the type as declared. */
    TYPE_ARGUMENTS_COUNT("Wrong %1$s arguments count (%2$s) for type: %3$s", Raised.COMPILING),
    /** A type given another number of type variables than it declares: the number given, the type as declared. */
    TYPE_VARIABLES_COUNT("Wrong type variables count (%1$s) for type: %2$s", Raised.COMPILING),
    /** A column spec naming a column its relation does not have: the name, the relation's columns as lite prints
     *  them. Both upstreams refuse it at compile for a Relation, whose columns are its type's (legend-pure's
     *  {@code _RelationType} column lookup). */
    COLUMN_UNKNOWN("unknown column '%1$s' in %2$s", Raised.COMPILING),
    /** A row's read of a column its relation does not have: the name, the relation's columns (an operand the sentence
     *  does not print, kept for {@link #LEGACY_TDS_COLUMN}). */
    ROW_COLUMN_UNKNOWN("relation has no column '%1$s'", Raised.COMPILING),
    /** A column a LEGACY TDS call names by a string ({@code groupBy}, {@code olapGroupBy}, {@code sort}, {@code join},
     *  {@code restrict}, {@code renameColumns}, a row's getter) that the table does not have: the name, the table's
     *  columns. legend-engine's {@code TabularDataSet} has no column types (its {@code tds.pure} functions take each
     *  column's name as a {@code String}), so it raises this only when the query runs; lite types a legacy TDS's
     *  columns ({@code docs/TDS_ERASURE_DESIGN_2026_09_11.md}) and meets it while typing, a compile error in lite's
     *  edition alone ({@code docs/designs/2026-12-20-legacy-tds-by-edition.md}). */
    LEGACY_TDS_COLUMN("unknown column '%1$s' in %2$s", Raised.RUNNING),
    /** A row's cell read at an offset the row does not have: the offset, the row's size. legend-pure raises it at run
     *  (its {@code at} native, {@code natives/essentials/collection/index/At.java}). */
    ELEMENT_AT_OFFSET("The system is trying to get an element at offset %1$s where the collection is of size %2$s",
            Raised.RUNNING),
    /** An execution environment read at a key none of its executions has: which key ({@code key}, {@code master key},
     *  {@code sub key}), its value, the environment (an {@code assert} of {@code meta::legend::service::get}). */
    ENVIRONMENT_KEY_UNKNOWN("The %1$s value provided is not present in the execution environment", Raised.RUNNING),
    /** An execution environment whose executions are grouped by a master key, read by one key: the environment. */
    ENVIRONMENT_SUBKEY_UNREAD("Please provide the subkey using function ->get(masterKey,subKey)", Raised.RUNNING),
    /** An execution environment whose executions are not grouped, read by two keys: the environment. */
    ENVIRONMENT_SUBKEY_UNKNOWN("Please use the function ->get(key)", Raised.RUNNING),
    /** A window frame whose literal start is after its end (the P2 checkpoint audit's M4, 2026-11-16: legend-pure's
     *  sentence was the product's until then). */
    WINDOW_FRAME_INVERTED("Invalid window frame boundary - lower bound of window frame cannot be greater than the upper"
            + " bound!", Raised.RUNNING),
    /** A window frame whose computed bounds, read by how they are written (-(n) before the current row, any other n
     *  after it), start after they end (register S170). Lite's own refusal, raised COMPILING: legend-engine computes
     *  the bound and runs {@code rows(1 - $n, 0)} for n = 2, its rows.pure assert firing only on the numbers it
     *  computes (the BE audit's finding 2, 2026-11-21: it was marked RUNNING). */
    WINDOW_FRAME_COMPUTED_INVERTED("Invalid window frame boundary - a computed bound's direction is read from how it"
            + " is written (-(n) is n before the current row, any other n after it), and this frame then starts after"
            + " where it ends: write the bound before the current row as -(n) (docs/SEMANTICS_REGISTER.md S170)",
            Raised.COMPILING),
    /** A relation column, or a value cast to a class, of a type the relation runtime does not hold: the type. legend-
     *  engine raises it at run, in its words (the relation natives, {@code AggregationShared}, {@code
     *  RelationNativeImplementation}; PCT's {@code testVariantColumn_modelOutputNotSupported} asserts it inside
     *  {@code assertError}). */
    TYPE_NOT_SUPPORTED_YET("The type %1$s is not supported yet!", Raised.RUNNING),
    /** A sub-day unit for {@code timeBucket} of a StrictDate. legend-engine raises it at run, in its words
     *  ({@code TimeBucketShared}; PCT's {@code timeBucket::strictDate} tests assert it inside {@code assertError}). */
    STRICT_DATE_BUCKET_UNIT("Unsupported duration unit for StrictDate. Units can only be: [YEARS, DAYS, MONTHS, WEEKS]",
            Raised.RUNNING),
    /** A class mapping id two sets of a mapping's include closure share: the first such id, the mapping (legend-engine's
     *  MappingValidator.validateMappingElementIds; the BE audit 2's M1, 2026-11-21: until then the ids listed with
     *  their mappings, lite's own). */
    DUPLICATE_CLASS_MAPPING_IDS("Duplicated class mappings found with ID '%1$s' in mapping '%2$s'", Raised.COMPILING),
    /** A mapping that lists one include twice: the include as written, the mapping (J10 of the edge audit, 2026-11-17;
     *  legend-engine's MappingCompilerExtension). */
    DUPLICATE_MAPPING_INCLUDE("Duplicated mapping include '%1$s' in mapping '%2$s'", Raised.COMPILING),
    /** An enumeration mapping id two enumeration mappings of a mapping's include closure share: the first such id,
     *  the mapping (legend-engine's MappingValidator.validateMappingElementIds, MappingValidator.java:255 at the pin;
     *  legend-pure refuses it too, "Duplicate mapping found with id"; 2026-12-19, the engine's own compile tests). */
    DUPLICATE_ENUMERATION_MAPPING_IDS("Duplicated enumeration mappings found with ID '%1$s' in mapping '%2$s'",
            Raised.COMPILING),
    /** An enumeration mapping whose source values are of more than one kind (text, whole numbers, another
     *  enumeration's values): the enumeration mapping's id, the mapping (legend-engine's
     *  MappingValidator.validateEnumerationMappings, MappingValidator.java:157 at the pin; legend-pure refuses it too,
     *  "Only one source Type is allowed for an Enumeration Mapping"; 2026-12-19). */
    ENUMERATION_MAPPING_SOURCE_TYPES("Only one type of source value (integer, string or an enum) is allowed for"
            + " enumeration mapping", Raised.COMPILING),
    /** A property mapping whose first join is written with a join type: the property, the mapping (legend-engine's
     *  HelperRelationalBuilder.validatePropertyMappings, HelperRelationalBuilder.java:1933 at the pin; legend-pure's
     *  grammar reads no join type there; 2026-12-19, the engine's own compile tests). */
    FIRST_JOIN_TYPED("Do not support specifying join type for the first join in the classMapping.", Raised.COMPILING),
    /** An association mapping's line naming a property its association does not have: the property, the association
     *  (legend-engine's HelperRelationalBuilder, HelperRelationalBuilder.java:1720 at the pin; legend-pure: "The
     *  property 'x' is unknown in the Element"; 2026-12-19). */
    MISSING_ASSOCIATION_PROPERTY("Can't find property '%1$s' in association '%2$s'", Raised.COMPILING),
    /** A mapping line, of a set or inside an embedded mapping, naming a property its class neither declares nor
     *  inherits: the property, then the class and its supertypes by name in legend-pure's resolution order, then Any
     *  (legend-engine's HelperModelBuilder.getAppliedProperty, HelperModelBuilder.java:516 at the pin; 2026-12-19).
     *  */
    MISSING_PROPERTY_IN_HIERARCHY("Can't find property '%1$s' in [%2$s]", Raised.COMPILING),
    /** A class a mapping maps by several sets of which not exactly one is the root: the class, how many sets, how many
     *  roots (legend-engine's MappingCompilerExtension, MappingCompilerExtension.java:162 at the pin; legend-pure
     *  refuses it too, in nearly the same words; 2026-12-19: until then two sets and no root loaded). */
    CLASS_MAPPING_ROOTS("Class '%1$s' is mapped by %2$s set implementations and has %3$s roots. There should be"
            + " exactly one root set implementation for the class, and it should be marked with a '*'",
            Raised.COMPILING),
    /** A store the text names that the model does not have (J10 of the edge audit, 2026-11-17; legend-engine's
     *  PureModel.getStore, PureModel.java:1241 at the pin; the BE audit 2's S8, 2026-11-21, corrected the citation). */
    MISSING_STORE("The store '%1$s' can't be found.", Raised.COMPILING),
    /** An element name the model defines more than once (J10 of the edge audit, 2026-11-17; legend-engine's
     *  PureModelContextDataValidator, PureModelContextDataValidator.java:53 at the pin; the BE audit 2's S8,
     *  2026-11-21, corrected the citation). */
    DUPLICATE_ELEMENT("Duplicated element '%1$s'", Raised.COMPILING),
    /** A class declaring one stored property twice: the class's name, the property (legend-pure's ClassValidator;
     *  the BE audit 2's S1, 2026-11-21: legend-engine compiles the model with a warning, "Found duplicated property",
     *  which lite said until then). */
    DUPLICATE_PROPERTY("Property conflict on class %1$s: property '%2$s' defined more than once", Raised.COMPILING),
    /** A class declaring one derived (qualified) property twice with one signature, its name, parameters and type:
     *  the class's name, the property (legend-pure's ClassValidator:199; legend-engine compiles it with no warning, its
     *  ClassValidator:52 "TODO: check for derived properties as well?"). Refused on every edition: S395, the user,
     *  2026-12-20, "Yes fail on duplicate derived properties everywhere". */
    DUPLICATE_QUALIFIED_PROPERTY("Property conflict on class %1$s: qualified property '%2$s' defined more than once",
            Raised.COMPILING),
    /** A default value on an optional property: the property (J10 of the edge audit, 2026-11-17; legend-pure's
     *  PropertyValidator). */
    DEFAULT_ON_OPTIONAL("Default values are supported only for mandatory fields, and property '%1$s' is optional.",
            Raised.COMPILING),
    /** An enumeration declaring a value twice: the enumeration's path, its duplicated values sorted and joined by
     *  ", " (legend-pure's EnumerationValidator; the BE audit 2's S1, 2026-11-21: legend-engine warns, "Found duplicated
     *  value", which lite said until then). */
    DUPLICATE_ENUM_VALUE("Enumeration %1$s has duplicate values: %2$s", Raised.COMPILING),
    /** A database condition's column its table or view does not have: the column, the relation's name (legend-pure's
     *  DatabaseProcessor, "in the table" for a view too; the BE audit 2's M1, 2026-11-21: until then lite added the
     *  condition and the database). */
    MISSING_STORE_COLUMN("The column '%1$s' can't be found in the table '%2$s'", Raised.COMPILING),
    /** A database condition's table the database does not have: the table, its schema ("default" where none is
     *  written), the database's name (legend-pure's DatabaseProcessor; the BE audit 2's M1, 2026-11-21: until then
     *  lite gave no schema, the database's path and the condition). */
    MISSING_STORE_TABLE("The table '%1$s' can't be found in the schema '%2$s' in the database '%3$s'",
            Raised.COMPILING),
    /** A database's join whose condition names no table: the join's name and its database are facts of the record
     *  (legend-engine's HelperRelationalBuilder.processDatabaseJoinSecondPass at the pin, 4.145.0, when it compiles
     *  the database, whether a mapping uses the join or not; the normalizer on demand, 2026-12-17, the user: "yeah that
     *  is a user error so should be compile error right?"). */
    JOIN_NO_TABLE("A join must refer to at least one table", Raised.COMPILING),
    /** A database's join whose condition names more than two tables (legend-engine's, as {@link #JOIN_NO_TABLE}). */
    JOIN_MANY_TABLES("A join can only contain 2 tables. Please use Join chains (using '>') in your mapping in order to "
            + "compose many of them.", Raised.COMPILING),
    /** A database's join whose condition names one table and no {@code {target}}: a self join with no direction
     *  (legend-engine's, as {@link #JOIN_NO_TABLE}). */
    JOIN_UNDIRECTED_SELF("The system can only find one table in the join. Please use the '{target}' notation in order "
            + "to define a directed self join.", Raised.COMPILING),
    /** A database's filter whose condition is a bare column or literal, not a condition: the filter, its database
     *  (lite's words; legend-pure's parser and legend-engine's compiler both refuse one, each its own way: the
     *  normalizer on demand, the design's amendment of 2026-12-18). */
    FILTER_NOT_A_CONDITION("The filter '%1$s' of the database '%2$s' is not a condition: a filter compares, tests "
            + "for null or calls a function", Raised.COMPILING),
    /** A view that maps one column name twice: the name, the view (legend-pure's ViewProcessor; legend-engine
     *  compiles such a view and reads the first mapping of the name, so the rule is legend-pure's edition's and
     *  lite's: views follow the edition, the user, 2026-12-19). */
    VIEW_COLUMN_REPEATED("Multiple columns named '%1$s' found in view %2$s", Raised.COMPILING),
    /** A view none of whose columns names a root table: the view (both upstream compilers', one sentence:
     *  legend-pure's ViewProcessing.identifyMainTable and legend-engine's HelperRelationalBuilder.identifyMainTable at
     *  the pins. A column that calls a function over two columns, or reads a literal, names none: {@code
     *  compiler.element.ViewRecord}; views follow the edition, 2026-12-20: until then lite's own words). */
    VIEW_NO_MAIN_TABLE("Unable to determine mainTable for View: %1$s", Raised.COMPILING),
    /** A view whose columns name more than one root table: the view, the tables' names sorted and joined by a comma
     *  (both upstream compilers', as {@link #VIEW_NO_MAIN_TABLE}; a column that navigates joins names the table its
     *  chain starts from). */
    VIEW_MAIN_TABLES("View: %1$s contains multiple main tables: [%2$s] there should be only one root Table for Views",
            Raised.COMPILING),
    /** A join a view navigates, in a column, a group-by key or its filter, that its database and the databases it
     *  includes do not declare: the join, the database's name (legend-pure's sentence, its DatabaseProcessor's;
     *  legend-engine refuses it too, in its own words. Until 2026-12-20 the view's lift met it, in lite's words,
     *  where no shape lite cannot write came first). */
    VIEW_JOIN_MISSING("The join '%1$s' has not been found in the database '%2$s'", Raised.COMPILING),
    /** A view's filter no database declares: the filter; the name of the database that was to declare it is a fact
     *  of the record (legend-pure's sentence; legend-engine refuses it too, in its own words, naming the database.
     *  A filter reached through joins is held to the same, which until 2026-12-20 nothing checked). */
    VIEW_FILTER_MISSING("The filter '%1$s' has not been found.", Raised.COMPILING),
    /** A view's column that reads a table of a database the view's own neither is nor includes, or a join's {@code
     *  {target}}, which has no table: the view, its database's path, the table's name, {@code null} for a {@code
     *  {target}} (legend-pure's ViewProcessing.validateColumnReferencesOnlyReferToOneDB; legend-engine has the check
     *  as a TODO and compiles such a view, so the rule is legend-pure's edition's and lite's: views follow the
     *  edition, the user, 2026-12-19). */
    VIEW_TABLE_OF_ANOTHER_DATABASE("All tables referenced in View: %1$s should come from the View's owning or included"
            + " DB: '%2$s', table: '%3$s' does not", Raised.COMPILING),
    /** A view whose filter reads a table the view does not join: the view, the table, the view's root table. Both
     *  upstream compilers compile such a view, and every query on it fails in legend-engine 4.145.0 ("T2 not found in
     *  unionBase, root, subselect", run 2026-12-20): an error of the model raised at run, which lite's edition refuses
     *  at compile and every edition at the first query that reads the view (check what is asked, the user,
     *  2026-12-20, docs/decisions/check-what-is-asked.md). */
    VIEW_TABLE_NOT_JOINED("The view %1$s reads the table '%2$s' in its filter, which it does not join: its root table"
            + " is '%3$s'", Raised.RUNNING),
    /** A view whose filter, reached through joins, reads another table than the one they end at: the view, the table,
     *  that end. Both upstream compilers compile such a view, and every query on it fails in legend-engine 4.145.0
     *  ("T not found in unionBase, root, ..."). */
    VIEW_FILTER_TABLE_NOT_ITS_JOINS("The view %1$s reads the table '%2$s' in its filter, whose joins end at the table"
            + " '%3$s'", Raised.RUNNING),
    /** An array lambda ({@code array_filter}, {@code array_transform}, {@code array_reduce}) whose collection is a
     *  column not declared SEMISTRUCTURED: the column, {@code ?} for a join's {@code {target}} column (legend-engine's
     *  HelperRelationalBuilder.resolveArrayElementType at the pin, 4.145.0, as every array-lambda kind here: the
     *  sentence is its own, and legend-pure has no such grammar; a view's column and a JSON column are refused too,
     *  as the real engine refuses them, 2026-12-19). */
    ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED("An array lambda operates on semi-structured data, but column '%1$s' is "
            + "not declared SEMISTRUCTURED", Raised.COMPILING),
    /** An array lambda whose collection is an {@code extractFromSemiStructured} naming a scalar type: the type as
     *  written. */
    ARRAY_LAMBDA_NOT_A_COLLECTION("An array lambda needs a collection: extract it with an array type such as "
            + "'INTEGER[]', or as 'SEMISTRUCTURED' when the shape is not known; found '%1$s'", Raised.COMPILING),
    /** An array lambda whose collection is an {@code array_transform} whose body is no typed extraction. */
    ARRAY_LAMBDA_TRANSFORM_ELEMENT("The element type of an array_transform used as a collection is only known when its "
            + "body is an extractFromSemiStructured naming a type", Raised.COMPILING),
    /** An array lambda whose collection is anything else (a function's result, a join's column, a literal, a
     *  lambda's parameter, an {@code array_reduce}). */
    ARRAY_LAMBDA_ELEMENT_UNKNOWN("An array lambda operates on a semi-structured column, an extractFromSemiStructured "
            + "of one, or another array operation; the element type cannot be determined otherwise", Raised.COMPILING),
    /** An element type an array lambda's collection names that its parameter cannot hold: the name, in capitals,
     *  its {@code []} taken off. */
    ARRAY_LAMBDA_ELEMENT_TYPE("'%1$s' is not a type an array lambda can bind its parameter to", Raised.COMPILING),
    /** An array lambda of another number of parameters than its function takes: the function, the number it takes,
     *  the number written. */
    ARRAY_LAMBDA_PARAMETERS("'%1$s' takes a lambda of %2$s parameter(s), found %3$s", Raised.COMPILING),
    /** An {@code array_reduce} of another number of arguments than three. */
    ARRAY_REDUCE_ARGUMENTS("'array_reduce' takes a collection, a lambda and a starting value", Raised.COMPILING),
    /** An {@code array_reduce} whose starting value is not a string or a whole number (legend-engine's
     *  resolveAccumulatorType; the real engine refuses a decimal one as well, its test of the value's class naming
     *  the column type {@code Double} where it means the number: followed, as its answer, 2026-12-19). */
    ARRAY_REDUCE_STARTING_VALUE("The starting value of 'array_reduce' must be a literal, so the accumulator can be "
            + "typed from it", Raised.COMPILING),
    /** A lambda's parameter read where no lambda around it declares it: the parameter. */
    LAMBDA_PARAMETER_NOT_IN_SCOPE("The lambda parameter '%1$s' is not in scope", Raised.COMPILING),
    /** A lambda written anywhere but as the second argument of an array function (lite's words: legend-engine's
     *  compiler fails on one with no sentence, an UnsupportedOperationException reported as "Error in" the
     *  element). */
    LAMBDA_OUT_OF_PLACE("A lambda is written only as the second argument of 'array_filter', 'array_transform' or "
            + "'array_reduce'", Raised.COMPILING),
    /** An {@code extractFromSemiStructured} whose path has a {@code [*]} segment and whose type is not a string
     *  (legend-engine's desugarWildcardExtraction, as the two kinds below). */
    WILDCARD_EXTRACTION_TYPE("The type of an extractFromSemiStructured with a [*] segment must be a literal",
            Raised.COMPILING),
    /** A {@code [*]} path whose type carries no {@code []}: the type as written. */
    WILDCARD_EXTRACTION_NOT_AN_ARRAY("A path containing [*] returns a collection, so its type must carry the array "
            + "suffix: '%1$s[]' rather than '%1$s'", Raised.COMPILING),
    /** A {@code [*]} path with nothing between two wildcards, or before the first: the path. */
    WILDCARD_EXTRACTION_EMPTY_SEGMENT("'%1$s' has an empty segment around a [*]", Raised.COMPILING),
    /** A table's milestoning clause naming a column the table does not declare: the column (legend-engine's
     *  HelperRelationalBuilder.getMilestoneColumn at the pin, 4.145.0, its clauses read in the order written and a
     *  clause's columns in its own; legend-pure refuses the same table, "Column: x not found in Table: T". Run
     *  through both, 26 tables, 2026-12-20). */
    MILESTONING_COLUMN_MISSING("Milestone column '%1$s' not found on table definition", Raised.COMPILING),
    /** A runtime that binds a store, other than the model store, to more than one connection: the count, the
     *  store's name (legend-engine's HelperRuntimeBuilder at the pin; legend-pure has no runtime grammar). */
    RUNTIME_STORE_CONNECTIONS("Found %1$s connections against store [%2$s] under a single runtime.",
            Raised.COMPILING),
    /** A reference to a relation (a table, a view, a tabular function) of a schema that the database and the
     *  databases it includes declare more than once, each schema block counted: the relation, the count, the schema,
     *  the database referenced (legend-engine's HelperRelationalBuilder.findRelation at the pin, its own rule:
     *  legend-pure compiles such a reference, so a rule of legend-engine's edition and lite's). */
    RELATION_FOUND_MORE_THAN_ONCE("The relation '%1$s' has been found %2$s times in the schema '%3$s' of the"
            + " database '%4$s'", Raised.COMPILING),
    /** A relational connection whose query generation configuration enables a feature legend-engine does not know:
     *  the feature, the known ones joined by ", " (HelperRelationalDatabaseConnectionBuilder at the pin;
     *  legend-pure has no connection grammar). */
    GENERATION_FEATURE_UNKNOWN("Unknown relational generation feature: %1$s. Known features are: [%2$s]",
            Raised.COMPILING),
    /** The same, of a feature the configuration disables: the feature (legend-engine's shorter sentence there). */
    GENERATION_FEATURE_UNKNOWN_DISABLED("Unknown relational generation feature: %1$s", Raised.COMPILING),
    /** A relational mapper that maps one schema or table twice in one list: the keys mapped twice, joined by ", " in
     *  the order written ({@code db.schema} or {@code db.schema.table}, the database as written: legend-engine's
     *  RelationalCompilerExtension.checkForDuplicates at the pin, which lists them in its hash map's order). */
    RELATIONAL_MAPPER_DUPLICATES("Found duplicated mappers for [%1$s]", Raised.COMPILING),
    /** A relational mapper's schema its database does not declare itself (a database mapper's or a schema mapper's),
     *  or that neither it nor a database it includes declares (a table mapper's): the schema, the database's name
     *  (legend-engine's HelperRelationalBuilder.getSchema and getAllTablesInSchema at the pin). */
    RELATIONAL_MAPPER_SCHEMA_MISSING("Can't find schema '%1$s' in database '%2$s'", Raised.COMPILING),
    /** A relational mapper's table that no schema of that name declares, in its database or one it includes (a view
     *  is no table here): the table, the schema (legend-engine's RelationalCompilerExtension.processTableMapper). */
    RELATIONAL_MAPPER_TABLE_MISSING("Can't find %1$s table in %2$s schema.", Raised.COMPILING),
    /** A connection's {@code relationalMapper} post-processor that names one mapper twice: the paths named twice,
     *  joined by ", " in the order written (legend-engine's RelationalCompilerExtension at the pin). */
    CONNECTION_RELATIONAL_MAPPER_DUPLICATES("Found duplicated relational mapper(s) [%1$s]", Raised.COMPILING),
    /** An element with no package: legend-engine's PureModelContextDataValidator at the pin, which legend-pure does
     *  not hold (it compiles an element of the root package), so a rule of legend-engine's edition and lite's
     *  ({@code compiler.element.EngineRules}). */
    ELEMENT_PACKAGE_REQUIRED("Element package is required", Raised.COMPILING),
    /** A class that names one supertype twice: the supertype, the class (legend-engine's ClassCompilerExtension at
     *  the pin; legend-pure compiles such a class, so a rule of legend-engine's edition and lite's). */
    DUPLICATED_SUPER_TYPE("Duplicated super type '%1$s' in class '%2$s'", Raised.COMPILING),
    /** An M2M property mapping whose expression's type is not in the class hierarchy of the type it maps to: the
     *  mapping, the property, the expression's type, the type (legend-engine's ClassMappingThirdPassBuilder at the
     *  pin; compiler.spec.M2mChecks). */
    M2M_PROPERTY_TYPE("Error in class mapping '%1$s' for property '%2$s' - Type error: '%3$s' is not in the class"
            + " hierarchy of '%4$s'", Raised.COMPILING),
    /** An M2M property mapping whose expression's multiplicity the property's does not subsume: the mapping, the
     *  property, the property's multiplicity, the expression's. */
    M2M_PROPERTY_MULTIPLICITY("Error in class mapping '%1$s' for property '%2$s' - Multiplicity error: %3$s doesn't"
            + " subsume %4$s", Raised.COMPILING),
    /** An M2M property mapping whose expression's type is a supertype of the type it maps to: a narrowing, written
     *  explicitly or refused, on every edition (docs/records/m2m-one-pass-2026-12-21.md; legend-engine compiles it,
     *  then cannot run it or reads a null: register m2m-narrowing-refused): the mapping, the property, the
     *  expression's type, the type. */
    M2M_PROPERTY_NARROWING("Error in class mapping '%1$s' for property '%2$s' - Type error: '%3$s' is not '%4$s' or"
            + " a subtype of it; write the narrowing explicitly: ->cast(@%4$s)", Raised.COMPILING),
    /** An M2M property mapping whose value, handed on to another set, is not of that set's source class itself:
     *  legend-pure's rule, on its edition (its words): the mapping, the property, the set's source class, the
     *  value's type. */
    M2M_PROPERTY_NOT_THE_SOURCE("Error in class mapping '%1$s' for property '%2$s' - Type Error: '%3$s' is not"
            + " '%4$s'", Raised.COMPILING),
    // a service's rules: legend-engine's ServiceCompilerExtensionImpl and HelperServiceBuilder at the pin, its words
    // (legend-pure has no service, so every edition holds them; compiler.element.ModelIntegrity, and the typer's
    // compile check for the rules that type a value)
    /** A service that writes both an ownership model and a list of owners. */
    SERVICE_OWNERSHIP_AND_OWNERS("Cannot use both ownership model and explicit owners list.", Raised.COMPILING),
    /** A multi execution with an empty executions block, or none and no {@code from} call to give its key. */
    SERVICE_MULTI_EXECUTION_EMPTY("Service multi execution must not be empty", Raised.COMPILING),
    /** A multi execution that lists no executions and reads an execution environment by a key that is no variable. The
     *  execution's key is that variable, which legend-engine takes from {@code get}'s first key and fails to find in
     *  any other ({@code getKeyFromFunctionDefinition}, a cast exception); lite's words. */
    SERVICE_MULTI_EXECUTION_KEY("A multi execution takes its key from the variable its query reads its execution"
            + " environment by, and here the key is not a variable: read the environment by the service's parameter,"
            + " ->get($key), or make the execution a Single one", Raised.COMPILING),
    /** A multi execution that names one key twice: the key. */
    SERVICE_EXECUTION_KEY_TWICE("Execution parameter with key '%1$s' already existed", Raised.COMPILING),
    /** A legacy test of the other execution's kind (a single test of a multi execution, or the reverse). */
    SERVICE_TEST_EXECUTION_MISMATCH("Test does not match execution type", Raised.COMPILING),
    /** A legacy multi execution test with no keyed test. */
    SERVICE_MULTI_TEST_EMPTY("Service multi execution test must not be empty", Raised.COMPILING),
    /** A legacy multi execution test that names one key twice: the key. */
    SERVICE_TEST_KEY_TWICE("Service test with key '%1$s' already existed", Raised.COMPILING),
    /** A legacy multi execution test's keys no execution has: the keys, joined by "', '" in the order written
     *  (legend-engine lists them in its hash set's order). */
    SERVICE_TEST_KEYS_WITHOUT_EXECUTION("Test(s) with key '%1$s' do not have a corresponding execution",
            Raised.COMPILING),
    /** Test suites that share an id (a service's, a mapping's): the ids written more than once, joined by ","
     *  (legend-engine's TestBuilderHelper and the service's own rule, one sentence). */
    TEST_SUITE_IDS_TWICE("Multiple testSuites found with ids : '%1$s'", Raised.COMPILING),
    /** A test suite with no test. */
    SERVICE_TEST_SUITE_EMPTY("Service TestSuites should have at least 1 test", Raised.COMPILING),
    /** A suite's tests that share an id: the ids, joined by ",". */
    TEST_IDS_TWICE("Multiple tests found with ids : '%1$s'", Raised.COMPILING),
    /** A service test with no assertion. */
    SERVICE_TEST_NO_ASSERT("Service Tests should have at least 1 assert", Raised.COMPILING),
    /** A test's assertions that share an id: the ids, joined by ",". */
    ASSERTION_IDS_TWICE("Multiple assertions found with ids : '%1$s'", Raised.COMPILING),
    /** A suite's data that writes both a connections block and a serviceTestData block. */
    SERVICE_TEST_DATA_BOTH("Service test data cannot have both 'connections' and 'serviceTestData' blocks populated;"
            + " use one or the other.", Raised.COMPILING),
    /** A test of a single execution that names keys. */
    SERVICE_TEST_KEYS_ON_SINGLE("Service Test cannot have keys for SingleExecution Tests", Raised.COMPILING),
    /** A test that gives no value for a parameter of the query that requires one: the parameter. */
    PARAMETER_VALUE_REQUIRED("Parameter value required for parameter: '%1$s'", Raised.COMPILING),
    /** A test's value for a parameter whose type is not the value's or a supertype of it: the parameter, the
     *  value's type, the parameter's (legend-engine's HelperModelBuilder.checkCompatibility). */
    PARAMETER_VALUE_TYPE("Parameter value type does not match with parameter type for parameter: '%1$s' -"
            + " Type error: '%2$s' is not a subtype of '%3$s'", Raised.COMPILING),
    /** A test's value for a parameter whose multiplicity does not subsume the value's: the parameter, the
     *  parameter's multiplicity, the value's. */
    PARAMETER_VALUE_MULTIPLICITY("Parameter value type does not match with parameter type for parameter:"
            + " '%1$s' - Multiplicity error: %2$s doesn't subsume %3$s", Raised.COMPILING),
    /** Post validations whose assertions share an id: the ids, joined by ",". */
    SERVICE_POST_VALIDATION_IDS_TWICE("Multiple post validation assertions found with ids : '%1$s'",
            Raised.COMPILING),
    /** A post validation whose parameters are not the query's, by count (a multi execution's counts its key): the
     *  validation's count, the query's. */
    SERVICE_POST_VALIDATION_PARAMETER_COUNT("Post validation parameter count '%1$s' does not match with service"
            + " parameter count '%2$s'", Raised.COMPILING),
    /** A post validation assertion whose function takes other than one parameter. */
    SERVICE_POST_VALIDATION_ONE_PARAMETER("Post validation assertion function expects 1 parameter", Raised.COMPILING),
    /** A post validation assertion whose parameter is not the query's result, by type and multiplicity: the
     *  parameter's, the query's (each printed as legend-engine prints a type and multiplicity). */
    SERVICE_POST_VALIDATION_TYPE("Post validation assertion function parameter type '%1$s' does not match with"
            + " service execution return type '%2$s'", Raised.COMPILING),
    // a ModelJoin association mapping's rules: legend-engine's HelperMappingBuilder and PropertyMappingBuilder at the
    // pin, its words (legend-pure has no ModelJoin; compiler.spec.ModelJoinChecks)
    /** A ModelJoin lambda of other than two parameters. */
    MODEL_JOIN_TWO_PARAMETERS("ModelJoin requires a lambda with exactly 2 parameters, e.g. {a:TypeA[1], b:TypeB[1] |"
            + " $a.prop == $b.prop} (param types optional)", Raised.COMPILING),
    /** A ModelJoin lambda whose typed parameters pair with no ordering of the ends: the two ends' class names, each
     *  parameter's name and type as written. */
    MODEL_JOIN_PARAMETER_TYPES("ModelJoin lambda parameter types do not match association property types: expected"
            + " one parameter of type '%1$s' and one of type '%2$s', got '%3$s:%4$s' and '%5$s:%6$s'",
            Raised.COMPILING),
    /** A self-association's ModelJoin lambda whose parameters are not named for its ends: the ends, the parameters. */
    MODEL_JOIN_SELF_NAMES("Self-association ModelJoin requires lambda parameter names to match the association"
            + " property names ('%1$s' and '%2$s'), got '%3$s' and '%4$s'", Raised.COMPILING),
    /** A ModelJoin lambda whose parameters pair with the ends neither by type nor by name: the parameters, the ends,
     *  the ends' class names. */
    MODEL_JOIN_UNPAIRED("Cannot pair ModelJoin lambda parameters '%1$s' and '%2$s' with association properties '%3$s'"
            + " and '%4$s'. Either type the parameters explicitly (e.g. {%1$s:%5$s[1], %2$s:%6$s[1] | ...}) or rename"
            + " the parameters to match the association property names ('%3$s' and '%4$s').", Raised.COMPILING),
    /** A ModelJoin lambda whose body is no Boolean[1]. */
    MODEL_JOIN_BOOLEAN("ModelJoin property mapping function should return 'Boolean[1]'", Raised.COMPILING),
    // a relation-function set's rules: legend-engine's MappingValidator and ClassMappingThirdPassBuilder at the pin,
    // its words (compiler.element.ModelIntegrity, compiler.spec.RelationFunctionChecks)
    /** A relation-function set's function that takes parameters. */
    RELATION_FUNCTION_ARGUMENTS("Relation mapping function expecting arguments is not supported!", Raised.COMPILING),
    /** A relation-function set's function that returns no Relation: the type it returns. */
    RELATION_FUNCTION_RETURNS("Relation mapping function should return a Relation! Found a %1$s instead.",
            Raised.COMPILING),
    /** A relation-function set's primary key column its function's relation does not return: the column, the set,
     *  the mapping, the columns it returns joined by ", ". */
    RELATION_FUNCTION_PRIMARY_KEY("Primary key column '%1$s' declared in class mapping '%2$s' (mapping '%3$s') is"
            + " not part of the columns returned by the relation function. Available columns: [%4$s]. Use"
            + " `~primaryKey: [col1, col2, ...]` referencing only columns from the relation function's output.",
            Raised.COMPILING),
    /** A relation-function set with a primary key whose function returns no relation of known columns: the
     *  function. */
    RELATION_FUNCTION_NO_COLUMNS("Cannot resolve primary key columns: relation function '%1$s' does not return a"
            + " concrete RelationType. Ensure the function body produces a typed relation (e.g., #>{db.table}#).",
            Raised.COMPILING),
    /** A function test's parameter value that names no parameter (legend-engine's HelperFunctionBuilder). */
    FUNCTION_TEST_VALUE_UNNAMED("No associated parameter found for value.", Raised.COMPILING),
    /** A function test with no assertion (legend-engine's TestBuilderHelper.validateNonEmptyTest). */
    TEST_NO_ASSERT("Tests should have at least 1 assert", Raised.COMPILING),
    /** A function test suite's test data that names one store twice: the stores, joined by ",". */
    FUNCTION_TEST_DATA_TWICE("Multiple test data found for stores : '%1$s'", Raised.COMPILING),
    /** A function test's parameter values that name no parameter of the function: the names, joined by ","
     *  (legend-engine's FunctionValidator lists them in its hash set's order; lite as written). */
    FUNCTION_TEST_VALUES_UNKNOWN("Parameter values not found in function parameter: %1$s", Raised.COMPILING),
    /** A mapping's test suite with no test (legend-engine's TestBuilderHelper.validateNonEmptySuite). */
    TEST_SUITE_EMPTY("TestSuites should have at least 1 test", Raised.COMPILING),
    /** A mapping's test with other than one assertion (legend-engine's TestCompilerHelper). */
    MAPPING_TEST_ONE_ASSERTION("Mapping Tests can only have one assertion", Raised.COMPILING),
    // a data quality rule's rules: legend-engine's DataQualityCompilerExtension and DataQualityValidationUtils at the
    // pin, its words (legend-pure has no such element; compiler.spec.DataQualityChecks)
    /** A rule's query or assertion of more than one statement. */
    DATA_QUALITY_ONE_STATEMENT("Multiline lambda is not supported.", Raised.COMPILING),
    /** A rule's query that gives no relation: the type it gives (an operand the sentence does not print). */
    DATA_QUALITY_NO_RELATION("Relation expected from lambda", Raised.COMPILING),
    /** A relation's rule that writes one validation's name twice: the name. */
    DATA_QUALITY_VALIDATION_TWICE("Duplicated validation '%1$s'", Raised.COMPILING),
    /** A row rule's assertion of other than one parameter: how many. */
    DATA_QUALITY_ROW_PARAMETER("Assertion should have one input param!%1$s", Raised.COMPILING),
    /** A row rule's assertion that gives no Boolean: the type it gives (an operand the sentence does not print). */
    DATA_QUALITY_ROW_BOOLEAN("Assertion should return Boolean", Raised.COMPILING),
    /** An assertion about a whole relation that takes no parameter of the relation's name: the name. */
    DATA_QUALITY_RELATION_PARAMETER("Assertion param '%1$s' is missing!", Raised.COMPILING),
    /** An assertion about a whole relation with a parameter that is not one of the query's: the parameter. */
    DATA_QUALITY_PARAMETER_UNKNOWN("Invalid parameter specified on assertion - %1$s. Please validate that it is exactly"
            + " the same as query parameters(name/type/multiplicity)", Raised.COMPILING),
    /** An assertion about a whole relation that ends in neither of the two functions a break is read from. */
    DATA_QUALITY_ASSERTION_END("Assertion should end in either assertRelationEmpty or assertRelationNotEmpty functions",
            Raised.COMPILING),
    /** A comparison that writes one of its columns twice, whatever their case: the field, the columns joined by
     *  ", ". */
    DATA_QUALITY_COLUMNS_TWICE("Duplicate %1$s column(s) found: [%2$s]", Raised.COMPILING),
    /** A comparison whose columns one side does not have: the field, the columns joined by ", ", the side. */
    DATA_QUALITY_COLUMNS_MISSING("%1$s column(s) [%2$s] not found in the %3$s relation", Raised.COMPILING),
    /** A comparison whose own digest column its side does not have: the side, the column. */
    DATA_QUALITY_DIGEST_MISSING("%1$sHashColumn '%2$s' is not present in the %1$s relation", Raised.COMPILING),
    /** A rule's test suite with no test: the rule's kind. */
    DATA_QUALITY_TEST_SUITE_EMPTY("%1$s TestSuites should have at least 1 test", Raised.COMPILING),
    /** A rule's test with no assertion: the rule's kind. */
    DATA_QUALITY_TEST_NO_ASSERT("%1$s Tests should have at least 1 assert", Raised.COMPILING),
    /** A rule's test with more than one assertion: the rule's kind. */
    DATA_QUALITY_TEST_ONE_ASSERT("%1$s Tests support only 1 assertion per test", Raised.COMPILING),
    /** A rule on a class whose tree holds neither a property nor a constraint its class has: lite's words
     *  (legend-engine says it as a broken constraint of its own metamodel). */
    DATA_QUALITY_TREE_EMPTY("The tree of a rule on a class names a property to show or a constraint of the class: this"
            + " one names neither", Raised.COMPILING),
    // and what legend-engine says only when it writes the rule's query (dataquality.pure), its words
    /** A constraint a rule names on an object below its own class: the property. */
    DATA_QUALITY_CONSTRAINT_NESTED("Nested constraints are not currently supported!", Raised.RUNNING),
    /** A relation's rule with no validation. */
    DATA_QUALITY_NO_VALIDATION("Expect at least one validation to exist on data quality validation", Raised.RUNNING),
    // and what it never says: lite's words
    /** A constraint a rule names that its class has not, nor any class above it: the constraint, the class. */
    DATA_QUALITY_CONSTRAINT_MISSING("The class '%2$s' has no constraint '%1$s'", Raised.RUNNING),
    /** A filter of a rule on a class that does not say of one object whether it is checked: how many parameters it
     *  takes, the type it gives. */
    DATA_QUALITY_FILTER("The filter of a rule on a class takes one object and gives a Boolean: this one takes %1$s and"
            + " gives %2$s", Raised.RUNNING),
    /** Two columns a comparison holds against each other whose types no two values are equal of: the source's column,
     *  its type, the target's column, its type. */
    DATA_QUALITY_TYPES_APART("The comparison holds '%1$s' of the source, which is %2$s, against '%3$s' of the target, which"
            + " is %4$s: two values are equal only when they have the same type and the same value, so every row would be"
            + " a break -- convert one side in the rule's query", Raised.RUNNING),
    /** A context a rule names that its data space has not: the context, the data space. */
    DATA_QUALITY_CONTEXT_MISSING("The data space '%2$s' has no execution context '%1$s'", Raised.RUNNING),
    /** An execution environment's execution that writes both a runtime and runtime components. */
    EXECUTION_ENVIRONMENT_RUNTIME_AND_COMPONENTS("Cannot use both runtime and runtime components", Raised.COMPILING),
    /** An execution environment's runtime components whose binding is no binding: why (legend-engine's words follow
     *  its own run of Pure's pathToElement, whose execution trace lite does not print). */
    EXECUTION_ENVIRONMENT_BINDING("Cannot resolve binding. Error: %1$s", Raised.COMPILING),
    /** A class's property that neither the class nor an association declares on it (legend-engine's
     *  HelperModelBuilder.getOwnedProperty: the class's own properties and its association ends, not a superclass's):
     *  the property, the class as written. */
    MISSING_OWNED_PROPERTY("Can't find property '%1$s' in class '%2$s'", Raised.COMPILING),
    /** A persistence's service that names an element that is no service (legend-engine's HelperPersistenceBuilder). */
    PERSISTENCE_SERVICE_UNDEFINED("Service '%1$s' is not defined", Raised.COMPILING),
    /** A persistence's relational sink whose database is no database. */
    PERSISTENCE_DATABASE_UNDEFINED("Database '%1$s' is not defined", Raised.COMPILING),
    /** A persistence's object storage sink whose binding is no binding. */
    PERSISTENCE_BINDING_UNDEFINED("Binding '%1$s' is not defined", Raised.COMPILING),
    /** A persistence's field (a delete field, a partition field, a version field, a milestoning derivation's field)
     *  that the model class does not declare itself: the field, the class (legend-engine's
     *  validateAndResolveProperty, the class's own properties only). */
    PERSISTENCE_PROPERTY_MISSING("Property '%1$s' must exist in class '%2$s'", Raised.COMPILING),
    /** A multi-flat target shape's part whose property is not of a class. */
    PERSISTENCE_MODEL_PROPERTY_NOT_CLASS("Target shape modelProperty '%1$s' must refer to a class.", Raised.COMPILING),
    /** A persistence's tests that write one id twice: the ids, joined by ",". */
    PERSISTENCE_TEST_IDS_TWICE("Multiple persistenceTest found with ids : '%1$s'", Raised.COMPILING),
    /** A persistence test's batches that write one id twice: the ids, joined by ",". */
    PERSISTENCE_TEST_BATCH_IDS_TWICE("Multiple testBatches found with ids : '%1$s'", Raised.COMPILING),
    /** A persistence context whose persistence names an element that is no persistence. */
    PERSISTENCE_CONTEXT_PERSISTENCE_UNDEFINED("Persistence '%1$s' is not defined", Raised.COMPILING),
    /** A relation-function set's property whose expression's multiplicity the property's does not subsume: the
     *  property, its multiplicity, the expression's (legend-engine's MappingValidator, legend-pure's
     *  RelationFunctionInstanceSetImplementationValidator). */
    RELATION_PROPERTY_MULTIPLICITY("Multiplicity Error: The property '%1$s' has a multiplicity range of %2$s when the"
            + " given expression has a multiplicity range of %3$s", Raised.COMPILING),
    /** {@code in} or a quantified comparison over a relation of other than one column: the function, the relation's
     *  type (legend-engine's Handlers.SingleColumnRelationInference; legend-pure compiles it). */
    RELATION_SINGLE_COLUMN("%1$s(..., Relation) expects a relation with a single column, got %2$s", Raised.COMPILING),
    /** {@code in} or a quantified comparison whose value and relation column are of no one type: the function, the
     *  value's type, the relation's type. */
    RELATION_VALUE_COLUMN_TYPE("%1$s(..., Relation) expects the value and the relation column to be of the same type,"
            + " got %2$s and %3$s", Raised.COMPILING),
    /** A mapping line read through a Binding whose property is not of a class: the property, its type's name
     *  (legend-engine's HelperRelationalBuilder and PropertyMappingBuilder; legend-pure has no binding transformer). */
    BINDING_TRANSFORMER_NOT_CLASS("Binding transformer can be used with complex properties only. Property '%1$s' return"
            + " type is '%2$s'", Raised.COMPILING),
    /** A mapping line read through a Binding whose property's class the binding's model unit does not hold: the
     *  class, the binding. */
    BINDING_TRANSFORMER_MODEL_UNIT("Class: %1$s should be included in modelUnit for binding: %2$s", Raised.COMPILING),
    /** A milestoned association end read with no date where the association has no other milestoned end: the
     *  property (legend-engine's MilestoningDatePropagationHelper, whose sentence names businesstemporal and its
     *  businessDate whatever the class's stereotype). */
    MILESTONED_END_NO_DATE("The property '%1$s' is milestoned with stereotypes: [ businesstemporal ] and requires date"
            + " parameters: [ businessDate ]", Raised.COMPILING),
    /** A data element that writes both embedded data and data resolvers (legend-engine's DataElementCompilerExtension,
     *  its first pass; legend-pure has no data element, so every edition holds the data rules). */
    DATA_BOTH("Data element cannot have both embedded data and data resolvers", Raised.COMPILING),
    /** A data element whose data is a reference to a data element. */
    DATA_REFERENCE_IN_DATA("Cannot use Data element reference in a Data element", Raised.COMPILING),
    /** A data reference whose element is no data element (legend-engine's EmbeddedDataCompilerHelper). */
    DATA_REFERENCE_NOT_DATA("Can only reference a Data element", Raised.COMPILING),
    /** Relation data that writes one relation element's path twice: the path, its parts joined by ".". */
    DATA_RELATION_PATH_TWICE("Duplicated relation element path: '%1$s'", Raised.COMPILING),
    /** Relational CSV data that writes one table twice: the schema and the table, joined by "." (legend-engine's
     *  RelationalEmbeddedDataCompiler). */
    DATA_CSV_TABLE_TWICE("Duplicated table name: '%1$s'", Raised.COMPILING),
    /** Model store data with no model's data. */
    DATA_MODEL_STORE_EMPTY("No data provided for Model Store", Raised.COMPILING),
    /** Model store data whose instances' type is not the class written for them: the class. */
    DATA_MODEL_INSTANCES_TYPE("Instance types does not align with associated type '%1$s'", Raised.COMPILING),
    /** A store's test data whose relation element's path is not a schema and a table (legend-engine's
     *  RelationalCompilerExtension, a store paired with relation data). */
    RELATION_ELEMENT_NOT_SCHEMA_TABLE("Each RelationElement for a database accessor must be of the form schema.table",
            Raised.COMPILING),
    /** A database condition's schema the database and its includes do not declare: the schema, the database's name
     *  (legend-pure's DatabaseProcessor.findTableForAlias, checked before the table; the BE audit 3's S1, 2026-11-21:
     *  until then the table's sentence). */
    MISSING_STORE_SCHEMA("The schema '%1$s' can't be found in the database '%2$s'", Raised.COMPILING),
    /** A Data element's table of no rows, not even a header: the element, the table (lite's own words: a project's
     *  data, no upstream sentence; stage B's BE, 2026-11-21: until then the plan carried the sentence). */
    DATA_TABLE_EMPTY("the Data element %1$s fills %2$s with no rows, not even a header", Raised.COMPILING),
    /** A Data element's table no Database of the model declares: the element, the table (lite's own words). */
    DATA_TABLE_UNDECLARED("the Data element %1$s fills %2$s, which no Database of the model declares",
            Raised.COMPILING),
    /** A Data element's table more than one Database declares: the element, the table, the Databases (lite's own). */
    DATA_TABLE_DECLARED_TWICE("the Data element %1$s fills %2$s, which more than one Database declares %3$s",
            Raised.COMPILING),
    /** A root graph-fetch tree with two subtype trees of one class: the class as written (legend-engine's
     *  HelperValueSpecificationBuilder.buildRootGraphFetchTree, checked before the tree's class is resolved). */
    GRAPH_TREE_SUBTYPE_REPEATED("There are multiple subTypeTrees having subType %1$s, Only one is allowed",
            Raised.COMPILING),
    /** A root graph-fetch tree's subtype tree naming a property the root level names, each by its alias, else its
     *  name: that identifier (legend-engine's HelperValueSpecificationBuilder.buildRootGraphFetchTree). */
    GRAPH_TREE_SUBTYPE_PROPERTY_AT_ROOT("Property \"%1$s\" is present at root level hence should not be specified at"
            + " subType level", Raised.COMPILING),
    /** A mapping's {@code include dataspace} of a data space with no default execution context: the data space
     *  (legend-engine's DataSpaceIncludedMappingHandler.resolveMapping; run on the engine runner at the pin,
     *  2026-12-20). */
    DATA_SPACE_INCLUDE_NO_DEFAULT("Dataspace %1$s has no default execution context and cannot be included as a"
            + " mapping.", Raised.COMPILING),
    /** A data space's default execution context that names none of its contexts: the name written, the data space
     *  (legend-engine's DataSpaceCompilerExtension, its first pass; run on the engine runner at the pin, 2026-12-20).
     *  Lite raises it where a mapping includes the data space. */
    DATA_SPACE_DEFAULT_CONTEXT_UNKNOWN("Default execution context '%1$s' does not match any existing execution"
            + " contexts", Raised.COMPILING),
    /** A mapping's {@code include dataspace} that names an element that is not a data space: its path (lite's own
     *  words: legend-engine fails with an internal ClassCastException, run on the engine runner at the pin,
     *  2026-12-20). */
    DATA_SPACE_INCLUDE_NOT_A_DATA_SPACE("'%1$s' is not a data space, so a mapping cannot include it as one",
            Raised.COMPILING),
    /** A mapping's {@code include dataspace} of a data space, or a query asked through one, whose execution context names
     *  neither a mapping nor a mapping provider: the context, the data space (lite's own words: the grammar refuses such a context, so
     *  only a model given as JSON writes one). */
    DATA_SPACE_CONTEXT_NO_MAPPING("The execution context '%1$s' of data space %2$s names no mapping and no mapping"
            + " provider, so no class can be read through it", Raised.COMPILING),
    /** A query asked through a data space, {@code ->from(space)}, that has no default execution context: the data space
     *  (lite's own words: legend-engine declares that {@code from} and registers no handler for it). */
    DATA_SPACE_ASKED_NO_DEFAULT("The data space %1$s has no default execution context: name the one to ask through,"
            + " ->from(%1$s->get('...'))", Raised.COMPILING),
    /** A data space read at a key that none of its execution contexts has: the key, the data space (an {@code assert} of
     *  {@code meta::pure::metamodel::dataSpace::get}). */
    DATA_SPACE_KEY_UNKNOWN("The key value provided is not present in the dataspace contexts", Raised.RUNNING);

    private final String sentence;
    private final Raised raised;

    CompileKind(String sentence, Raised raised) {
        this.sentence = sentence;
        this.raised = raised;
    }

    /** WHERE UPSTREAM RAISES A KIND, stated on every kind -- no default (the user's ruling of 2026-11-21, "D", and
     *  the question of ~03:40: "is it just empirical ... or is it some knowable knowledge"): from how Pure works, read
     *  in the pinned sources. {@link #COMPILING}: legend-pure's compiler or legend-engine's (PureModel, its compiler
     *  extensions, legend-pure's validators -- each kind's javadoc names its upstream source): the
     *  program does not load. {@link #RUNNING}: a function's evaluation -- a native's code, or an {@code assert} in a
     *  Pure function's body -- each kind citing its source. */
    public enum Raised {
        COMPILING,
        RUNNING
    }

    /** Whether legend-pure (or legend-engine's Pure) raises this error when the expression RUNS, not when the program
     *  compiles -- read from the pinned sources, the kind's javadoc citing them. Lite finds it while planning; in a
     *  test body it is planned as a failure and raised at its turn, where an {@code assertError} catches it as
     *  upstream's does. Any other compile error in a test body refuses the body at planning (the user's ruling of
     *  2026-11-21, "D"; {@code testexecutionplan.Failures#planned}). */
    public boolean atRun() {
        return raised == Raised.RUNNING;
    }

    /** Whether {@code e} is an error whose kind its upstream raises when the expression runs ({@link #atRun}): what
     *  lite's edition refuses at compile and the others at the first query that reaches it
     *  (docs/decisions/check-what-is-asked.md). The first error of the chain that states a record decides: a frame
     *  ("in call to ..., argument n") re-raises a refusal with no record of its own and the refusal as its cause. */
    public static boolean raisedAtRun(Throwable e) {
        for (Throwable c = e; c != null; c = c.getCause()) {
            if (c instanceof LegendError le && le.record() != null) {
                return le.record().code() instanceof CompileKind k && k.atRun();
            }
        }
        return false;
    }

    @Override
    public String family() {
        return "compile";
    }

    /** The number of values this kind's sentence names: its highest {@code %n$s} (the BE audit 5's L6, 2026-11-21: a
     *  reader checks a record's values by it, never by String.format's failure). A record carries at least these; it
     *  may carry more, facts its sentence does not print (the BE audit 6's L-2). */
    public int arity() {
        int most = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("%(\\d+)\\$s").matcher(sentence);
        while (m.find()) {
            most = Math.max(most, Integer.parseInt(m.group(1)));
        }
        return most;
    }

    /** Lite's sentence of this kind over {@code operands}. */
    @Override
    public String sentence(java.util.List<String> operands) {
        return String.format(java.util.Locale.ROOT, sentence, operands.toArray());
    }
}
