// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! The one error catalog, as data (main's stage B BE, the one error model, 2026-11-21; ported 2026-11-30 under the
//! owner's ruling 48, "the error catalog: Rust follows main's"): `com.legend.error.ErrorCode`, `CompileKind` and
//! `ErrorRecord` of main at `8d6bc27c5`, one Rust type per Java one, each kind's code, operands and sentence byte for
//! byte.
//!
//! What stays Java (ruling 48): `ErrorKind` (the run's kinds; lite-error's own [`crate::ErrorKind`] is the package's
//! classes, an older name) and `AssertKind`; and `FrameKind`, which only the typer (G) and the test judges frame an
//! error with -- nothing D, E or F raises passes through a frame, so a Rust record holds none (the oracle tools print
//! a Java record's frames and position, so one that had any would differ).
//!
//! Values are UTF-16 units, as Java's strings are; a sentence substitutes them unit for unit, so a lone surrogate in a
//! name survives. The kinds are main's, in main's declaration order, then the port's own block (the coordinator's
//! condition 3 under ruling 48, 2026-11-30; since stage O the port's kinds live only here, and
//! rust/oracles/error/listed-differences.tsv lists them).
//!
//! Stage R (2027-01-02, the resync with main at e1ec68ff6f): main's catalog is 173 kinds (27 at 5947f98e7b; 146 added,
//! none removed, none re-worded, the new ones declared among the old), every one here in main's order, its name,
//! sentence and `Raised` read from main's `CompileKind.java` and held to rust/oracles/error/catalog.tsv line for line.
//! A new kind's doc comment is main's javadoc. Main's `MISSING_PROPERTY_IN_HIERARCHY` is the kind the port's own
//! block held under that name, the same line: it sits in main's position now.

use std::fmt;

/// `CompileKind.Raised`: where upstream raises a kind -- when the program compiles, or when the expression runs.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Raised {
    Compiling,
    Running,
}

macro_rules! compile_kinds {
    ($($(#[$doc:meta])* $kind:ident = $name:literal, $template:expr, $raised:ident;)*) => {
        /// `com.legend.error.CompileKind`: the kind of a compile error, and its sentence -- a format over its operands,
        /// positional (`%1$s`, ...), upstream's words wherever upstream has one (the one catalog, the user's ruling of
        /// 2026-11-21). In Java's declaration order.
        #[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
        pub enum CompileKind {
            $($(#[$doc])* $kind,)*
        }

        impl CompileKind {
            /// Java's `values()`, in declaration order.
            pub const VALUES: &'static [CompileKind] = &[$(CompileKind::$kind,)*];

            /// Java's `name()`.
            pub fn name(self) -> &'static str {
                match self {
                    $(CompileKind::$kind => $name,)*
                }
            }

            /// The kind's sentence as Java declares it: a format over the operands.
            pub fn template(self) -> &'static str {
                match self {
                    $(CompileKind::$kind => $template,)*
                }
            }

            /// Where upstream raises the kind (`CompileKind.raised`).
            pub fn raised(self) -> Raised {
                match self {
                    $(CompileKind::$kind => Raised::$raised,)*
                }
            }
        }
    };
}

compile_kinds! {
    /// An element the text names that the model does not have: its kind's noun and its name.
    Missing = "MISSING", "Can't find %1$s '%2$s'", Compiling;
    /// A profile the text names that the model does not have.
    MissingProfile = "MISSING_PROFILE", "Can't find the profile '%1$s'", Compiling;
    /// A stereotype or a tag a profile does not define: the member's noun, its name, the profile.
    MissingProfileMember = "MISSING_PROFILE_MEMBER", "Can't find %1$s '%2$s' in profile '%3$s'", Compiling;
    /// A class mapping a union names that its mapping does not have: the set id, the mapping.
    MissingClassMapping = "MISSING_CLASS_MAPPING", "Can't find class mapping '%1$s' in mapping '%2$s'", Compiling;
    /// A class mapping whose properties read several tables and names none as its main one: the class's name, the
    /// tables.
    MainTableUnnamed = "MAIN_TABLE_UNNAMED",
        "Can't find the main table for class '%1$s'. Please specify a main table using the ~mainTable directive.",
        Compiling;
    /// A class mapping whose properties read tables of several databases: the class's name, the databases.
    MainTableDatabasesInconsistent = "MAIN_TABLE_DATABASES_INCONSISTENT",
        "Can't find the main table for class '%1$s'. Inconsistent database definitions for the mapping", Compiling;
    /// An association declaring another number of properties than two: the association's path (legend-engine's
    /// AssociationCompilerExtension, its first pass; raised where the element is read into the model, which holds an
    /// association as its two ends).
    AssociationProperties = "ASSOCIATION_PROPERTIES", "Expected 2 properties for an association '%1$s'", Compiling;
    /// An association one of whose ends is Any: the association (legend-engine's AssociationCompilerExtension at the
    /// pin; legend-pure refuses it too, by its rule of repositories).
    AssociationToAny = "ASSOCIATION_TO_ANY", "Associations to Any are not allowed. Found in '%1$s'", Compiling;
    /// A class extending a type that is not a class: the class's name, the supertype.
    InvalidSupertype = "INVALID_SUPERTYPE",
        "Invalid supertype: '%1$s' cannot extend '%2$s' as it is not a class.", Compiling;
    /// A generic type given another number of arguments than it declares: the arguments' kind, the number given, the
    /// type as declared.
    TypeArgumentsCount = "TYPE_ARGUMENTS_COUNT", "Wrong %1$s arguments count (%2$s) for type: %3$s", Compiling;
    /// A type given another number of type variables than it declares: the number given, the type as declared.
    TypeVariablesCount = "TYPE_VARIABLES_COUNT", "Wrong type variables count (%1$s) for type: %2$s", Compiling;
    /// A column spec naming a column its relation does not have: the name, the relation's columns as lite prints them.
    /// Both upstreams refuse it at compile for a Relation, whose columns are its type's (legend-pure's `_RelationType`
    /// column lookup).
    ColumnUnknown = "COLUMN_UNKNOWN", "unknown column '%1$s' in %2$s", Compiling;
    /// A row's read of a column its relation does not have: the name, the relation's columns (an operand the sentence
    /// does not print, kept for `LEGACY_TDS_COLUMN`).
    RowColumnUnknown = "ROW_COLUMN_UNKNOWN", "relation has no column '%1$s'", Compiling;
    /// A column a LEGACY TDS call names by a string (`groupBy`, `olapGroupBy`, `sort`, `join`, `restrict`,
    /// `renameColumns`, a row's getter) that the table does not have: the name, the table's columns. legend-engine's
    /// `TabularDataSet` has no column types (its `tds.pure` functions take each column's name as a `String`), so it
    /// raises this only when the query runs; lite types a legacy TDS's columns
    /// (`docs/TDS_ERASURE_DESIGN_2026_09_11.md`) and meets it while typing, a compile error in lite's edition alone
    /// (`docs/designs/2026-12-20-legacy-tds-by-edition.md`).
    LegacyTdsColumn = "LEGACY_TDS_COLUMN", "unknown column '%1$s' in %2$s", Running;
    /// A row's cell read at an offset the row does not have: the offset, the row's size (legend-pure, at run).
    ElementAtOffset = "ELEMENT_AT_OFFSET",
        "The system is trying to get an element at offset %1$s where the collection is of size %2$s", Running;
    /// An execution environment read at a key none of its executions has: which key (`key`, `master key`, `sub key`),
    /// its value, the environment (an `assert` of `meta::legend::service::get`).
    EnvironmentKeyUnknown = "ENVIRONMENT_KEY_UNKNOWN",
        "The %1$s value provided is not present in the execution environment", Running;
    /// An execution environment whose executions are grouped by a master key, read by one key: the environment.
    EnvironmentSubkeyUnread = "ENVIRONMENT_SUBKEY_UNREAD",
        "Please provide the subkey using function ->get(masterKey,subKey)", Running;
    /// An execution environment whose executions are not grouped, read by two keys: the environment.
    EnvironmentSubkeyUnknown = "ENVIRONMENT_SUBKEY_UNKNOWN", "Please use the function ->get(key)", Running;
    /// A window frame whose literal start is after its end.
    WindowFrameInverted = "WINDOW_FRAME_INVERTED",
        "Invalid window frame boundary - lower bound of window frame cannot be greater than the upper bound!", Running;
    /// A window frame whose computed bounds, read by how they are written, start after they end (register S170):
    /// lite's own refusal.
    WindowFrameComputedInverted = "WINDOW_FRAME_COMPUTED_INVERTED",
        concat!(
            "Invalid window frame boundary - a computed bound's direction is read from how it is written (-(n)",
            " is n before the current row, any other n after it), and this frame then starts after where it",
            " ends: write the bound before the current row as -(n) (docs/SEMANTICS_REGISTER.md S170)",
        ),
        Compiling;
    /// A relation column, or a value cast to a class, of a type the relation runtime does not hold: the type.
    TypeNotSupportedYet = "TYPE_NOT_SUPPORTED_YET", "The type %1$s is not supported yet!", Running;
    /// A sub-day unit for `timeBucket` of a StrictDate.
    StrictDateBucketUnit = "STRICT_DATE_BUCKET_UNIT",
        "Unsupported duration unit for StrictDate. Units can only be: [YEARS, DAYS, MONTHS, WEEKS]", Running;
    /// A class mapping id two sets of a mapping's include closure share: the first such id, the mapping.
    DuplicateClassMappingIds = "DUPLICATE_CLASS_MAPPING_IDS",
        "Duplicated class mappings found with ID '%1$s' in mapping '%2$s'", Compiling;
    /// A mapping that lists one include twice: the include as written, the mapping.
    DuplicateMappingInclude = "DUPLICATE_MAPPING_INCLUDE",
        "Duplicated mapping include '%1$s' in mapping '%2$s'", Compiling;
    /// An enumeration mapping id two enumeration mappings of a mapping's include closure share: the first such id, the
    /// mapping (legend-engine's MappingValidator.validateMappingElementIds, MappingValidator.java:255 at the pin;
    /// legend-pure refuses it too, "Duplicate mapping found with id"; 2026-12-19, the engine's own compile tests).
    DuplicateEnumerationMappingIds = "DUPLICATE_ENUMERATION_MAPPING_IDS",
        "Duplicated enumeration mappings found with ID '%1$s' in mapping '%2$s'", Compiling;
    /// An enumeration mapping whose source values are of more than one kind (text, whole numbers, another enumeration's
    /// values): the enumeration mapping's id, the mapping (legend-engine's
    /// MappingValidator.validateEnumerationMappings, MappingValidator.java:157 at the pin; legend-pure refuses it too,
    /// "Only one source Type is allowed for an Enumeration Mapping"; 2026-12-19).
    EnumerationMappingSourceTypes = "ENUMERATION_MAPPING_SOURCE_TYPES",
        "Only one type of source value (integer, string or an enum) is allowed for enumeration mapping", Compiling;
    /// A property mapping whose first join is written with a join type: the property, the mapping (legend-engine's
    /// HelperRelationalBuilder.validatePropertyMappings, HelperRelationalBuilder.java:1933 at the pin; legend-pure's
    /// grammar reads no join type there; 2026-12-19, the engine's own compile tests).
    FirstJoinTyped = "FIRST_JOIN_TYPED",
        "Do not support specifying join type for the first join in the classMapping.", Compiling;
    /// An association mapping's line naming a property its association does not have: the property, the association
    /// (legend-engine's HelperRelationalBuilder, HelperRelationalBuilder.java:1720 at the pin; legend-pure: "The
    /// property 'x' is unknown in the Element"; 2026-12-19).
    MissingAssociationProperty = "MISSING_ASSOCIATION_PROPERTY",
        "Can't find property '%1$s' in association '%2$s'", Compiling;
    /// A mapping line, of a set or inside an embedded mapping, naming a property its class neither declares nor
    /// inherits: the property, then the class and its supertypes by name in legend-pure's resolution order, then Any
    /// (legend-engine's HelperModelBuilder.getAppliedProperty, HelperModelBuilder.java:516 at the pin; 2026-12-19).
    MissingPropertyInHierarchy = "MISSING_PROPERTY_IN_HIERARCHY", "Can't find property '%1$s' in [%2$s]", Compiling;
    /// A class a mapping maps by several sets of which not exactly one is the root: the class, how many sets, how many
    /// roots (legend-engine's MappingCompilerExtension, MappingCompilerExtension.java:162 at the pin; legend-pure
    /// refuses it too, in nearly the same words; 2026-12-19: until then two sets and no root loaded).
    ClassMappingRoots = "CLASS_MAPPING_ROOTS",
        concat!(
            "Class '%1$s' is mapped by %2$s set implementations and has %3$s roots. There should be exactly one",
            " root set implementation for the class, and it should be marked with a '*'",
        ),
        Compiling;
    /// A store the text names that the model does not have.
    MissingStore = "MISSING_STORE", "The store '%1$s' can't be found.", Compiling;
    /// An element name the model defines more than once.
    DuplicateElement = "DUPLICATE_ELEMENT", "Duplicated element '%1$s'", Compiling;
    /// A class declaring one stored property twice: the class's name, the property.
    DuplicateProperty = "DUPLICATE_PROPERTY",
        "Property conflict on class %1$s: property '%2$s' defined more than once", Compiling;
    /// A class declaring one derived (qualified) property twice with one signature, its name, parameters and type: the
    /// class's name, the property (legend-pure's ClassValidator:199; legend-engine compiles it with no warning, its
    /// ClassValidator:52 "TODO: check for derived properties as well?"). Refused on every edition: S395, the user,
    /// 2026-12-20, "Yes fail on duplicate derived properties everywhere".
    DuplicateQualifiedProperty = "DUPLICATE_QUALIFIED_PROPERTY",
        "Property conflict on class %1$s: qualified property '%2$s' defined more than once", Compiling;
    /// A default value on an optional property: the property.
    DefaultOnOptional = "DEFAULT_ON_OPTIONAL",
        "Default values are supported only for mandatory fields, and property '%1$s' is optional.", Compiling;
    /// An enumeration declaring a value twice: the enumeration's path, its duplicated values sorted and joined by ", ".
    DuplicateEnumValue = "DUPLICATE_ENUM_VALUE", "Enumeration %1$s has duplicate values: %2$s", Compiling;
    /// A database condition's column its table or view does not have: the column, the relation's name.
    MissingStoreColumn = "MISSING_STORE_COLUMN", "The column '%1$s' can't be found in the table '%2$s'", Compiling;
    /// A database condition's table the database does not have: the table, its schema, the database's name.
    MissingStoreTable = "MISSING_STORE_TABLE",
        "The table '%1$s' can't be found in the schema '%2$s' in the database '%3$s'", Compiling;
    /// A database's join whose condition names no table: the join's name and its database are facts of the record
    /// (legend-engine's HelperRelationalBuilder.processDatabaseJoinSecondPass at the pin, 4.145.0, when it compiles the
    /// database, whether a mapping uses the join or not; the normalizer on demand, 2026-12-17, the user: "yeah that is
    /// a user error so should be compile error right?").
    JoinNoTable = "JOIN_NO_TABLE", "A join must refer to at least one table", Compiling;
    /// A database's join whose condition names more than two tables (legend-engine's, as `JOIN_NO_TABLE`).
    JoinManyTables = "JOIN_MANY_TABLES",
        concat!(
            "A join can only contain 2 tables. Please use Join chains (using '>') in your mapping in order to",
            " compose many of them.",
        ),
        Compiling;
    /// A database's join whose condition names one table and no `{target}`: a self join with no direction
    /// (legend-engine's, as `JOIN_NO_TABLE`).
    JoinUndirectedSelf = "JOIN_UNDIRECTED_SELF",
        concat!(
            "The system can only find one table in the join. Please use the '{target}' notation in order to",
            " define a directed self join.",
        ),
        Compiling;
    /// A database's filter whose condition is a bare column or literal, not a condition: the filter, its database
    /// (lite's words; legend-pure's parser and legend-engine's compiler both refuse one, each its own way: the
    /// normalizer on demand, the design's amendment of 2026-12-18).
    FilterNotACondition = "FILTER_NOT_A_CONDITION",
        concat!(
            "The filter '%1$s' of the database '%2$s' is not a condition: a filter compares, tests for null or",
            " calls a function",
        ),
        Compiling;
    /// A view that maps one column name twice: the name, the view (legend-pure's ViewProcessor; legend-engine compiles
    /// such a view and reads the first mapping of the name, so the rule is legend-pure's edition's and lite's: views
    /// follow the edition, the user, 2026-12-19).
    ViewColumnRepeated = "VIEW_COLUMN_REPEATED", "Multiple columns named '%1$s' found in view %2$s", Compiling;
    /// A view none of whose columns names a root table: the view (both upstream compilers', one sentence: legend-pure's
    /// ViewProcessing.identifyMainTable and legend-engine's HelperRelationalBuilder.identifyMainTable at the pins. A
    /// column that calls a function over two columns, or reads a literal, names none: `compiler.element.ViewRecord`;
    /// views follow the edition, 2026-12-20: until then lite's own words).
    ViewNoMainTable = "VIEW_NO_MAIN_TABLE", "Unable to determine mainTable for View: %1$s", Compiling;
    /// A view whose columns name more than one root table: the view, the tables' names sorted and joined by a comma
    /// (both upstream compilers', as `VIEW_NO_MAIN_TABLE`; a column that navigates joins names the table its chain
    /// starts from).
    ViewMainTables = "VIEW_MAIN_TABLES",
        "View: %1$s contains multiple main tables: [%2$s] there should be only one root Table for Views", Compiling;
    /// A join a view navigates, in a column, a group-by key or its filter, that its database and the databases it
    /// includes do not declare: the join, the database's name (legend-pure's sentence, its DatabaseProcessor's;
    /// legend-engine refuses it too, in its own words. Until 2026-12-20 the view's lift met it, in lite's words, where
    /// no shape lite cannot write came first).
    ViewJoinMissing = "VIEW_JOIN_MISSING", "The join '%1$s' has not been found in the database '%2$s'", Compiling;
    /// A view's filter no database declares: the filter; the name of the database that was to declare it is a fact of
    /// the record (legend-pure's sentence; legend-engine refuses it too, in its own words, naming the database. A
    /// filter reached through joins is held to the same, which until 2026-12-20 nothing checked).
    ViewFilterMissing = "VIEW_FILTER_MISSING", "The filter '%1$s' has not been found.", Compiling;
    /// A view's column that reads a table of a database the view's own neither is nor includes, or a join's `{target}`,
    /// which has no table: the view, its database's path, the table's name, `null` for a `{target}` (legend-pure's
    /// ViewProcessing.validateColumnReferencesOnlyReferToOneDB; legend-engine has the check as a TODO and compiles such
    /// a view, so the rule is legend-pure's edition's and lite's: views follow the edition, the user, 2026-12-19).
    ViewTableOfAnotherDatabase = "VIEW_TABLE_OF_ANOTHER_DATABASE",
        concat!(
            "All tables referenced in View: %1$s should come from the View's owning or included DB: '%2$s',",
            " table: '%3$s' does not",
        ),
        Compiling;
    /// A view whose filter reads a table the view does not join: the view, the table, the view's root table. Both
    /// upstream compilers compile such a view, and every query on it fails in legend-engine 4.145.0 ("T2 not found in
    /// unionBase, root, subselect", run 2026-12-20): an error of the model raised at run, which lite's edition refuses
    /// at compile and every edition at the first query that reads the view (check what is asked, the user, 2026-12-20,
    /// docs/decisions/check-what-is-asked.md).
    ViewTableNotJoined = "VIEW_TABLE_NOT_JOINED",
        "The view %1$s reads the table '%2$s' in its filter, which it does not join: its root table is '%3$s'", Running;
    /// A view whose filter, reached through joins, reads another table than the one they end at: the view, the table,
    /// that end. Both upstream compilers compile such a view, and every query on it fails in legend-engine 4.145.0 ("T
    /// not found in unionBase, root, ...").
    ViewFilterTableNotItsJoins = "VIEW_FILTER_TABLE_NOT_ITS_JOINS",
        "The view %1$s reads the table '%2$s' in its filter, whose joins end at the table '%3$s'", Running;
    /// An array lambda (`array_filter`, `array_transform`, `array_reduce`) whose collection is a column not declared
    /// SEMISTRUCTURED: the column, `?` for a join's `{target}` column (legend-engine's
    /// HelperRelationalBuilder.resolveArrayElementType at the pin, 4.145.0, as every array-lambda kind here: the
    /// sentence is its own, and legend-pure has no such grammar; a view's column and a JSON column are refused too, as
    /// the real engine refuses them, 2026-12-19).
    ArrayLambdaColumnNotSemistructured = "ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED",
        "An array lambda operates on semi-structured data, but column '%1$s' is not declared SEMISTRUCTURED", Compiling;
    /// An array lambda whose collection is an `extractFromSemiStructured` naming a scalar type: the type as written.
    ArrayLambdaNotACollection = "ARRAY_LAMBDA_NOT_A_COLLECTION",
        concat!(
            "An array lambda needs a collection: extract it with an array type such as 'INTEGER[]', or as",
            " 'SEMISTRUCTURED' when the shape is not known; found '%1$s'",
        ),
        Compiling;
    /// An array lambda whose collection is an `array_transform` whose body is no typed extraction.
    ArrayLambdaTransformElement = "ARRAY_LAMBDA_TRANSFORM_ELEMENT",
        concat!(
            "The element type of an array_transform used as a collection is only known when its body is an",
            " extractFromSemiStructured naming a type",
        ),
        Compiling;
    /// An array lambda whose collection is anything else (a function's result, a join's column, a literal, a lambda's
    /// parameter, an `array_reduce`).
    ArrayLambdaElementUnknown = "ARRAY_LAMBDA_ELEMENT_UNKNOWN",
        concat!(
            "An array lambda operates on a semi-structured column, an extractFromSemiStructured of one, or",
            " another array operation; the element type cannot be determined otherwise",
        ),
        Compiling;
    /// An element type an array lambda's collection names that its parameter cannot hold: the name, in capitals, its
    /// `[]` taken off.
    ArrayLambdaElementType = "ARRAY_LAMBDA_ELEMENT_TYPE",
        "'%1$s' is not a type an array lambda can bind its parameter to", Compiling;
    /// An array lambda of another number of parameters than its function takes: the function, the number it takes, the
    /// number written.
    ArrayLambdaParameters = "ARRAY_LAMBDA_PARAMETERS",
        "'%1$s' takes a lambda of %2$s parameter(s), found %3$s", Compiling;
    /// An `array_reduce` of another number of arguments than three.
    ArrayReduceArguments = "ARRAY_REDUCE_ARGUMENTS",
        "'array_reduce' takes a collection, a lambda and a starting value", Compiling;
    /// An `array_reduce` whose starting value is not a string or a whole number (legend-engine's
    /// resolveAccumulatorType; the real engine refuses a decimal one as well, its test of the value's class naming the
    /// column type `Double` where it means the number: followed, as its answer, 2026-12-19).
    ArrayReduceStartingValue = "ARRAY_REDUCE_STARTING_VALUE",
        "The starting value of 'array_reduce' must be a literal, so the accumulator can be typed from it", Compiling;
    /// A lambda's parameter read where no lambda around it declares it: the parameter.
    LambdaParameterNotInScope = "LAMBDA_PARAMETER_NOT_IN_SCOPE",
        "The lambda parameter '%1$s' is not in scope", Compiling;
    /// A lambda written anywhere but as the second argument of an array function (lite's words: legend-engine's
    /// compiler fails on one with no sentence, an UnsupportedOperationException reported as "Error in" the element).
    LambdaOutOfPlace = "LAMBDA_OUT_OF_PLACE",
        "A lambda is written only as the second argument of 'array_filter', 'array_transform' or 'array_reduce'",
        Compiling;
    /// An `extractFromSemiStructured` whose path has a `[*]` segment and whose type is not a string (legend-engine's
    /// desugarWildcardExtraction, as the two kinds below).
    WildcardExtractionType = "WILDCARD_EXTRACTION_TYPE",
        "The type of an extractFromSemiStructured with a [*] segment must be a literal", Compiling;
    /// A `[*]` path whose type carries no `[]`: the type as written.
    WildcardExtractionNotAnArray = "WILDCARD_EXTRACTION_NOT_AN_ARRAY",
        concat!(
            "A path containing [*] returns a collection, so its type must carry the array suffix: '%1$s[]'",
            " rather than '%1$s'",
        ),
        Compiling;
    /// A `[*]` path with nothing between two wildcards, or before the first: the path.
    WildcardExtractionEmptySegment = "WILDCARD_EXTRACTION_EMPTY_SEGMENT",
        "'%1$s' has an empty segment around a [*]", Compiling;
    /// A table's milestoning clause naming a column the table does not declare: the column (legend-engine's
    /// HelperRelationalBuilder.getMilestoneColumn at the pin, 4.145.0, its clauses read in the order written and a
    /// clause's columns in its own; legend-pure refuses the same table, "Column: x not found in Table: T". Run through
    /// both, 26 tables, 2026-12-20).
    MilestoningColumnMissing = "MILESTONING_COLUMN_MISSING",
        "Milestone column '%1$s' not found on table definition", Compiling;
    /// A runtime that binds a store, other than the model store, to more than one connection: the count, the store's
    /// name (legend-engine's HelperRuntimeBuilder at the pin; legend-pure has no runtime grammar).
    RuntimeStoreConnections = "RUNTIME_STORE_CONNECTIONS",
        "Found %1$s connections against store [%2$s] under a single runtime.", Compiling;
    /// A reference to a relation (a table, a view, a tabular function) of a schema that the database and the databases
    /// it includes declare more than once, each schema block counted: the relation, the count, the schema, the database
    /// referenced (legend-engine's HelperRelationalBuilder.findRelation at the pin, its own rule: legend-pure compiles
    /// such a reference, so a rule of legend-engine's edition and lite's).
    RelationFoundMoreThanOnce = "RELATION_FOUND_MORE_THAN_ONCE",
        "The relation '%1$s' has been found %2$s times in the schema '%3$s' of the database '%4$s'", Compiling;
    /// A relational connection whose query generation configuration enables a feature legend-engine does not know: the
    /// feature, the known ones joined by ", " (HelperRelationalDatabaseConnectionBuilder at the pin; legend-pure has no
    /// connection grammar).
    GenerationFeatureUnknown = "GENERATION_FEATURE_UNKNOWN",
        "Unknown relational generation feature: %1$s. Known features are: [%2$s]", Compiling;
    /// The same, of a feature the configuration disables: the feature (legend-engine's shorter sentence there).
    GenerationFeatureUnknownDisabled = "GENERATION_FEATURE_UNKNOWN_DISABLED",
        "Unknown relational generation feature: %1$s", Compiling;
    /// A relational mapper that maps one schema or table twice in one list: the keys mapped twice, joined by ", " in
    /// the order written (`db.schema` or `db.schema.table`, the database as written: legend-engine's
    /// RelationalCompilerExtension.checkForDuplicates at the pin, which lists them in its hash map's order).
    RelationalMapperDuplicates = "RELATIONAL_MAPPER_DUPLICATES", "Found duplicated mappers for [%1$s]", Compiling;
    /// A relational mapper's schema its database does not declare itself (a database mapper's or a schema mapper's), or
    /// that neither it nor a database it includes declares (a table mapper's): the schema, the database's name
    /// (legend-engine's HelperRelationalBuilder.getSchema and getAllTablesInSchema at the pin).
    RelationalMapperSchemaMissing = "RELATIONAL_MAPPER_SCHEMA_MISSING",
        "Can't find schema '%1$s' in database '%2$s'", Compiling;
    /// A relational mapper's table that no schema of that name declares, in its database or one it includes (a view is
    /// no table here): the table, the schema (legend-engine's RelationalCompilerExtension.processTableMapper).
    RelationalMapperTableMissing = "RELATIONAL_MAPPER_TABLE_MISSING",
        "Can't find %1$s table in %2$s schema.", Compiling;
    /// A connection's `relationalMapper` post-processor that names one mapper twice: the paths named twice, joined by
    /// ", " in the order written (legend-engine's RelationalCompilerExtension at the pin).
    ConnectionRelationalMapperDuplicates = "CONNECTION_RELATIONAL_MAPPER_DUPLICATES",
        "Found duplicated relational mapper(s) [%1$s]", Compiling;
    /// An element with no package: legend-engine's PureModelContextDataValidator at the pin, which legend-pure does not
    /// hold (it compiles an element of the root package), so a rule of legend-engine's edition and lite's
    /// (`compiler.element.EngineRules`).
    ElementPackageRequired = "ELEMENT_PACKAGE_REQUIRED", "Element package is required", Compiling;
    /// A class that names one supertype twice: the supertype, the class (legend-engine's ClassCompilerExtension at the
    /// pin; legend-pure compiles such a class, so a rule of legend-engine's edition and lite's).
    DuplicatedSuperType = "DUPLICATED_SUPER_TYPE", "Duplicated super type '%1$s' in class '%2$s'", Compiling;
    /// An M2M property mapping whose expression's type is not in the class hierarchy of the type it maps to: the
    /// mapping, the property, the expression's type, the type (legend-engine's ClassMappingThirdPassBuilder at the pin;
    /// compiler.spec.M2mChecks).
    M2mPropertyType = "M2M_PROPERTY_TYPE",
        concat!(
            "Error in class mapping '%1$s' for property '%2$s' - Type error: '%3$s' is not in the class",
            " hierarchy of '%4$s'",
        ),
        Compiling;
    /// An M2M property mapping whose expression's multiplicity the property's does not subsume: the mapping, the
    /// property, the property's multiplicity, the expression's.
    M2mPropertyMultiplicity = "M2M_PROPERTY_MULTIPLICITY",
        "Error in class mapping '%1$s' for property '%2$s' - Multiplicity error: %3$s doesn't subsume %4$s", Compiling;
    /// An M2M property mapping whose expression's type is a supertype of the type it maps to: a narrowing, written
    /// explicitly or refused, on every edition (docs/records/m2m-one-pass-2026-12-21.md; legend-engine compiles it,
    /// then cannot run it or reads a null: register m2m-narrowing-refused): the mapping, the property, the expression's
    /// type, the type.
    M2mPropertyNarrowing = "M2M_PROPERTY_NARROWING",
        concat!(
            "Error in class mapping '%1$s' for property '%2$s' - Type error: '%3$s' is not '%4$s' or a subtype",
            " of it; write the narrowing explicitly: ->cast(@%4$s)",
        ),
        Compiling;
    /// An M2M property mapping whose value, handed on to another set, is not of that set's source class itself:
    /// legend-pure's rule, on its edition (its words): the mapping, the property, the set's source class, the value's
    /// type.
    M2mPropertyNotTheSource = "M2M_PROPERTY_NOT_THE_SOURCE",
        "Error in class mapping '%1$s' for property '%2$s' - Type Error: '%3$s' is not '%4$s'", Compiling;
    /// A service that writes both an ownership model and a list of owners.
    ServiceOwnershipAndOwners = "SERVICE_OWNERSHIP_AND_OWNERS",
        "Cannot use both ownership model and explicit owners list.", Compiling;
    /// A multi execution with an empty executions block, or none and no `from` call to give its key.
    ServiceMultiExecutionEmpty = "SERVICE_MULTI_EXECUTION_EMPTY",
        "Service multi execution must not be empty", Compiling;
    /// A multi execution that lists no executions and reads an execution environment by a key that is no variable. The
    /// execution's key is that variable, which legend-engine takes from `get`'s first key and fails to find in any
    /// other (`getKeyFromFunctionDefinition`, a cast exception); lite's words.
    ServiceMultiExecutionKey = "SERVICE_MULTI_EXECUTION_KEY",
        concat!(
            "A multi execution takes its key from the variable its query reads its execution environment by, and",
            " here the key is not a variable: read the environment by the service's parameter, ->get($key), or",
            " make the execution a Single one",
        ),
        Compiling;
    /// A multi execution that names one key twice: the key.
    ServiceExecutionKeyTwice = "SERVICE_EXECUTION_KEY_TWICE",
        "Execution parameter with key '%1$s' already existed", Compiling;
    /// A legacy test of the other execution's kind (a single test of a multi execution, or the reverse).
    ServiceTestExecutionMismatch = "SERVICE_TEST_EXECUTION_MISMATCH", "Test does not match execution type", Compiling;
    /// A legacy multi execution test with no keyed test.
    ServiceMultiTestEmpty = "SERVICE_MULTI_TEST_EMPTY", "Service multi execution test must not be empty", Compiling;
    /// A legacy multi execution test that names one key twice: the key.
    ServiceTestKeyTwice = "SERVICE_TEST_KEY_TWICE", "Service test with key '%1$s' already existed", Compiling;
    /// A legacy multi execution test's keys no execution has: the keys, joined by "', '" in the order written
    /// (legend-engine lists them in its hash set's order).
    ServiceTestKeysWithoutExecution = "SERVICE_TEST_KEYS_WITHOUT_EXECUTION",
        "Test(s) with key '%1$s' do not have a corresponding execution", Compiling;
    /// Test suites that share an id (a service's, a mapping's): the ids written more than once, joined by ","
    /// (legend-engine's TestBuilderHelper and the service's own rule, one sentence).
    TestSuiteIdsTwice = "TEST_SUITE_IDS_TWICE", "Multiple testSuites found with ids : '%1$s'", Compiling;
    /// A test suite with no test.
    ServiceTestSuiteEmpty = "SERVICE_TEST_SUITE_EMPTY", "Service TestSuites should have at least 1 test", Compiling;
    /// A suite's tests that share an id: the ids, joined by ",".
    TestIdsTwice = "TEST_IDS_TWICE", "Multiple tests found with ids : '%1$s'", Compiling;
    /// A service test with no assertion.
    ServiceTestNoAssert = "SERVICE_TEST_NO_ASSERT", "Service Tests should have at least 1 assert", Compiling;
    /// A test's assertions that share an id: the ids, joined by ",".
    AssertionIdsTwice = "ASSERTION_IDS_TWICE", "Multiple assertions found with ids : '%1$s'", Compiling;
    /// A suite's data that writes both a connections block and a serviceTestData block.
    ServiceTestDataBoth = "SERVICE_TEST_DATA_BOTH",
        concat!(
            "Service test data cannot have both 'connections' and 'serviceTestData' blocks populated; use one or",
            " the other.",
        ),
        Compiling;
    /// A test of a single execution that names keys.
    ServiceTestKeysOnSingle = "SERVICE_TEST_KEYS_ON_SINGLE",
        "Service Test cannot have keys for SingleExecution Tests", Compiling;
    /// A test that gives no value for a parameter of the query that requires one: the parameter.
    ParameterValueRequired = "PARAMETER_VALUE_REQUIRED", "Parameter value required for parameter: '%1$s'", Compiling;
    /// A test's value for a parameter whose type is not the value's or a supertype of it: the parameter, the value's
    /// type, the parameter's (legend-engine's HelperModelBuilder.checkCompatibility).
    ParameterValueType = "PARAMETER_VALUE_TYPE",
        concat!(
            "Parameter value type does not match with parameter type for parameter: '%1$s' - Type error: '%2$s'",
            " is not a subtype of '%3$s'",
        ),
        Compiling;
    /// A test's value for a parameter whose multiplicity does not subsume the value's: the parameter, the parameter's
    /// multiplicity, the value's.
    ParameterValueMultiplicity = "PARAMETER_VALUE_MULTIPLICITY",
        concat!(
            "Parameter value type does not match with parameter type for parameter: '%1$s' - Multiplicity error:",
            " %2$s doesn't subsume %3$s",
        ),
        Compiling;
    /// Post validations whose assertions share an id: the ids, joined by ",".
    ServicePostValidationIdsTwice = "SERVICE_POST_VALIDATION_IDS_TWICE",
        "Multiple post validation assertions found with ids : '%1$s'", Compiling;
    /// A post validation whose parameters are not the query's, by count (a multi execution's counts its key): the
    /// validation's count, the query's.
    ServicePostValidationParameterCount = "SERVICE_POST_VALIDATION_PARAMETER_COUNT",
        "Post validation parameter count '%1$s' does not match with service parameter count '%2$s'", Compiling;
    /// A post validation assertion whose function takes other than one parameter.
    ServicePostValidationOneParameter = "SERVICE_POST_VALIDATION_ONE_PARAMETER",
        "Post validation assertion function expects 1 parameter", Compiling;
    /// A post validation assertion whose parameter is not the query's result, by type and multiplicity: the
    /// parameter's, the query's (each printed as legend-engine prints a type and multiplicity).
    ServicePostValidationType = "SERVICE_POST_VALIDATION_TYPE",
        concat!(
            "Post validation assertion function parameter type '%1$s' does not match with service execution",
            " return type '%2$s'",
        ),
        Compiling;
    /// A ModelJoin lambda of other than two parameters.
    ModelJoinTwoParameters = "MODEL_JOIN_TWO_PARAMETERS",
        concat!(
            "ModelJoin requires a lambda with exactly 2 parameters, e.g. {a:TypeA[1], b:TypeB[1] | $a.prop ==",
            " $b.prop} (param types optional)",
        ),
        Compiling;
    /// A ModelJoin lambda whose typed parameters pair with no ordering of the ends: the two ends' class names, each
    /// parameter's name and type as written.
    ModelJoinParameterTypes = "MODEL_JOIN_PARAMETER_TYPES",
        concat!(
            "ModelJoin lambda parameter types do not match association property types: expected one parameter of",
            " type '%1$s' and one of type '%2$s', got '%3$s:%4$s' and '%5$s:%6$s'",
        ),
        Compiling;
    /// A self-association's ModelJoin lambda whose parameters are not named for its ends: the ends, the parameters.
    ModelJoinSelfNames = "MODEL_JOIN_SELF_NAMES",
        concat!(
            "Self-association ModelJoin requires lambda parameter names to match the association property names",
            " ('%1$s' and '%2$s'), got '%3$s' and '%4$s'",
        ),
        Compiling;
    /// A ModelJoin lambda whose parameters pair with the ends neither by type nor by name: the parameters, the ends,
    /// the ends' class names.
    ModelJoinUnpaired = "MODEL_JOIN_UNPAIRED",
        concat!(
            "Cannot pair ModelJoin lambda parameters '%1$s' and '%2$s' with association properties '%3$s' and",
            " '%4$s'. Either type the parameters explicitly (e.g. {%1$s:%5$s[1], %2$s:%6$s[1] | ...}) or rename",
            " the parameters to match the association property names ('%3$s' and '%4$s').",
        ),
        Compiling;
    /// A ModelJoin lambda whose body is no Boolean[1].
    ModelJoinBoolean = "MODEL_JOIN_BOOLEAN",
        "ModelJoin property mapping function should return 'Boolean[1]'", Compiling;
    /// A relation-function set's function that takes parameters.
    RelationFunctionArguments = "RELATION_FUNCTION_ARGUMENTS",
        "Relation mapping function expecting arguments is not supported!", Compiling;
    /// A relation-function set's function that returns no Relation: the type it returns.
    RelationFunctionReturns = "RELATION_FUNCTION_RETURNS",
        "Relation mapping function should return a Relation! Found a %1$s instead.", Compiling;
    /// A relation-function set's primary key column its function's relation does not return: the column, the set, the
    /// mapping, the columns it returns joined by ", ".
    RelationFunctionPrimaryKey = "RELATION_FUNCTION_PRIMARY_KEY",
        concat!(
            "Primary key column '%1$s' declared in class mapping '%2$s' (mapping '%3$s') is not part of the",
            " columns returned by the relation function. Available columns: [%4$s]. Use `~primaryKey: [col1,",
            " col2, ...]` referencing only columns from the relation function's output.",
        ),
        Compiling;
    /// A relation-function set with a primary key whose function returns no relation of known columns: the function.
    RelationFunctionNoColumns = "RELATION_FUNCTION_NO_COLUMNS",
        concat!(
            "Cannot resolve primary key columns: relation function '%1$s' does not return a concrete",
            " RelationType. Ensure the function body produces a typed relation (e.g., #>{db.table}#).",
        ),
        Compiling;
    /// A function test's parameter value that names no parameter (legend-engine's HelperFunctionBuilder).
    FunctionTestValueUnnamed = "FUNCTION_TEST_VALUE_UNNAMED", "No associated parameter found for value.", Compiling;
    /// A function test with no assertion (legend-engine's TestBuilderHelper.validateNonEmptyTest).
    TestNoAssert = "TEST_NO_ASSERT", "Tests should have at least 1 assert", Compiling;
    /// A function test suite's test data that names one store twice: the stores, joined by ",".
    FunctionTestDataTwice = "FUNCTION_TEST_DATA_TWICE", "Multiple test data found for stores : '%1$s'", Compiling;
    /// A function test's parameter values that name no parameter of the function: the names, joined by ","
    /// (legend-engine's FunctionValidator lists them in its hash set's order; lite as written).
    FunctionTestValuesUnknown = "FUNCTION_TEST_VALUES_UNKNOWN",
        "Parameter values not found in function parameter: %1$s", Compiling;
    /// A mapping's test suite with no test (legend-engine's TestBuilderHelper.validateNonEmptySuite).
    TestSuiteEmpty = "TEST_SUITE_EMPTY", "TestSuites should have at least 1 test", Compiling;
    /// A mapping's test with other than one assertion (legend-engine's TestCompilerHelper).
    MappingTestOneAssertion = "MAPPING_TEST_ONE_ASSERTION", "Mapping Tests can only have one assertion", Compiling;
    /// A rule's query or assertion of more than one statement.
    DataQualityOneStatement = "DATA_QUALITY_ONE_STATEMENT", "Multiline lambda is not supported.", Compiling;
    /// A rule's query that gives no relation: the type it gives (an operand the sentence does not print).
    DataQualityNoRelation = "DATA_QUALITY_NO_RELATION", "Relation expected from lambda", Compiling;
    /// A relation's rule that writes one validation's name twice: the name.
    DataQualityValidationTwice = "DATA_QUALITY_VALIDATION_TWICE", "Duplicated validation '%1$s'", Compiling;
    /// A row rule's assertion of other than one parameter: how many.
    DataQualityRowParameter = "DATA_QUALITY_ROW_PARAMETER", "Assertion should have one input param!%1$s", Compiling;
    /// A row rule's assertion that gives no Boolean: the type it gives (an operand the sentence does not print).
    DataQualityRowBoolean = "DATA_QUALITY_ROW_BOOLEAN", "Assertion should return Boolean", Compiling;
    /// An assertion about a whole relation that takes no parameter of the relation's name: the name.
    DataQualityRelationParameter = "DATA_QUALITY_RELATION_PARAMETER", "Assertion param '%1$s' is missing!", Compiling;
    /// An assertion about a whole relation with a parameter that is not one of the query's: the parameter.
    DataQualityParameterUnknown = "DATA_QUALITY_PARAMETER_UNKNOWN",
        concat!(
            "Invalid parameter specified on assertion - %1$s. Please validate that it is exactly the same as",
            " query parameters(name/type/multiplicity)",
        ),
        Compiling;
    /// An assertion about a whole relation that ends in neither of the two functions a break is read from.
    DataQualityAssertionEnd = "DATA_QUALITY_ASSERTION_END",
        "Assertion should end in either assertRelationEmpty or assertRelationNotEmpty functions", Compiling;
    /// A comparison that writes one of its columns twice, whatever their case: the field, the columns joined by ", ".
    DataQualityColumnsTwice = "DATA_QUALITY_COLUMNS_TWICE", "Duplicate %1$s column(s) found: [%2$s]", Compiling;
    /// A comparison whose columns one side does not have: the field, the columns joined by ", ", the side.
    DataQualityColumnsMissing = "DATA_QUALITY_COLUMNS_MISSING",
        "%1$s column(s) [%2$s] not found in the %3$s relation", Compiling;
    /// A comparison whose own digest column its side does not have: the side, the column.
    DataQualityDigestMissing = "DATA_QUALITY_DIGEST_MISSING",
        "%1$sHashColumn '%2$s' is not present in the %1$s relation", Compiling;
    /// A rule's test suite with no test: the rule's kind.
    DataQualityTestSuiteEmpty = "DATA_QUALITY_TEST_SUITE_EMPTY",
        "%1$s TestSuites should have at least 1 test", Compiling;
    /// A rule's test with no assertion: the rule's kind.
    DataQualityTestNoAssert = "DATA_QUALITY_TEST_NO_ASSERT", "%1$s Tests should have at least 1 assert", Compiling;
    /// A rule's test with more than one assertion: the rule's kind.
    DataQualityTestOneAssert = "DATA_QUALITY_TEST_ONE_ASSERT",
        "%1$s Tests support only 1 assertion per test", Compiling;
    /// A rule on a class whose tree holds neither a property nor a constraint its class has: lite's words
    /// (legend-engine says it as a broken constraint of its own metamodel).
    DataQualityTreeEmpty = "DATA_QUALITY_TREE_EMPTY",
        "The tree of a rule on a class names a property to show or a constraint of the class: this one names neither",
        Compiling;
    /// A constraint a rule names on an object below its own class: the property.
    DataQualityConstraintNested = "DATA_QUALITY_CONSTRAINT_NESTED",
        "Nested constraints are not currently supported!", Running;
    /// A relation's rule with no validation.
    DataQualityNoValidation = "DATA_QUALITY_NO_VALIDATION",
        "Expect at least one validation to exist on data quality validation", Running;
    /// A constraint a rule names that its class has not, nor any class above it: the constraint, the class.
    DataQualityConstraintMissing = "DATA_QUALITY_CONSTRAINT_MISSING",
        "The class '%2$s' has no constraint '%1$s'", Running;
    /// A filter of a rule on a class that does not say of one object whether it is checked: how many parameters it
    /// takes, the type it gives.
    DataQualityFilter = "DATA_QUALITY_FILTER",
        "The filter of a rule on a class takes one object and gives a Boolean: this one takes %1$s and gives %2$s",
        Running;
    /// Two columns a comparison holds against each other whose types no two values are equal of: the source's column,
    /// its type, the target's column, its type.
    DataQualityTypesApart = "DATA_QUALITY_TYPES_APART",
        concat!(
            "The comparison holds '%1$s' of the source, which is %2$s, against '%3$s' of the target, which is",
            " %4$s: two values are equal only when they have the same type and the same value, so every row",
            " would be a break -- convert one side in the rule's query",
        ),
        Running;
    /// A context a rule names that its data space has not: the context, the data space.
    DataQualityContextMissing = "DATA_QUALITY_CONTEXT_MISSING",
        "The data space '%2$s' has no execution context '%1$s'", Running;
    /// An execution environment's execution that writes both a runtime and runtime components.
    ExecutionEnvironmentRuntimeAndComponents = "EXECUTION_ENVIRONMENT_RUNTIME_AND_COMPONENTS",
        "Cannot use both runtime and runtime components", Compiling;
    /// An execution environment's runtime components whose binding is no binding: why (legend-engine's words follow its
    /// own run of Pure's pathToElement, whose execution trace lite does not print).
    ExecutionEnvironmentBinding = "EXECUTION_ENVIRONMENT_BINDING", "Cannot resolve binding. Error: %1$s", Compiling;
    /// A class's property that neither the class nor an association declares on it (legend-engine's
    /// HelperModelBuilder.getOwnedProperty: the class's own properties and its association ends, not a superclass's):
    /// the property, the class as written.
    MissingOwnedProperty = "MISSING_OWNED_PROPERTY", "Can't find property '%1$s' in class '%2$s'", Compiling;
    /// A persistence's service that names an element that is no service (legend-engine's HelperPersistenceBuilder).
    PersistenceServiceUndefined = "PERSISTENCE_SERVICE_UNDEFINED", "Service '%1$s' is not defined", Compiling;
    /// A persistence's relational sink whose database is no database.
    PersistenceDatabaseUndefined = "PERSISTENCE_DATABASE_UNDEFINED", "Database '%1$s' is not defined", Compiling;
    /// A persistence's object storage sink whose binding is no binding.
    PersistenceBindingUndefined = "PERSISTENCE_BINDING_UNDEFINED", "Binding '%1$s' is not defined", Compiling;
    /// A persistence's field (a delete field, a partition field, a version field, a milestoning derivation's field)
    /// that the model class does not declare itself: the field, the class (legend-engine's validateAndResolveProperty,
    /// the class's own properties only).
    PersistencePropertyMissing = "PERSISTENCE_PROPERTY_MISSING",
        "Property '%1$s' must exist in class '%2$s'", Compiling;
    /// A multi-flat target shape's part whose property is not of a class.
    PersistenceModelPropertyNotClass = "PERSISTENCE_MODEL_PROPERTY_NOT_CLASS",
        "Target shape modelProperty '%1$s' must refer to a class.", Compiling;
    /// A persistence's tests that write one id twice: the ids, joined by ",".
    PersistenceTestIdsTwice = "PERSISTENCE_TEST_IDS_TWICE",
        "Multiple persistenceTest found with ids : '%1$s'", Compiling;
    /// A persistence test's batches that write one id twice: the ids, joined by ",".
    PersistenceTestBatchIdsTwice = "PERSISTENCE_TEST_BATCH_IDS_TWICE",
        "Multiple testBatches found with ids : '%1$s'", Compiling;
    /// A persistence context whose persistence names an element that is no persistence.
    PersistenceContextPersistenceUndefined = "PERSISTENCE_CONTEXT_PERSISTENCE_UNDEFINED",
        "Persistence '%1$s' is not defined", Compiling;
    /// A relation-function set's property whose expression's multiplicity the property's does not subsume: the
    /// property, its multiplicity, the expression's (legend-engine's MappingValidator, legend-pure's
    /// RelationFunctionInstanceSetImplementationValidator).
    RelationPropertyMultiplicity = "RELATION_PROPERTY_MULTIPLICITY",
        concat!(
            "Multiplicity Error: The property '%1$s' has a multiplicity range of %2$s when the given expression",
            " has a multiplicity range of %3$s",
        ),
        Compiling;
    /// `in` or a quantified comparison over a relation of other than one column: the function, the relation's type
    /// (legend-engine's Handlers.SingleColumnRelationInference; legend-pure compiles it).
    RelationSingleColumn = "RELATION_SINGLE_COLUMN",
        "%1$s(..., Relation) expects a relation with a single column, got %2$s", Compiling;
    /// `in` or a quantified comparison whose value and relation column are of no one type: the function, the value's
    /// type, the relation's type.
    RelationValueColumnType = "RELATION_VALUE_COLUMN_TYPE",
        "%1$s(..., Relation) expects the value and the relation column to be of the same type, got %2$s and %3$s",
        Compiling;
    /// A mapping line read through a Binding whose property is not of a class: the property, its type's name
    /// (legend-engine's HelperRelationalBuilder and PropertyMappingBuilder; legend-pure has no binding transformer).
    BindingTransformerNotClass = "BINDING_TRANSFORMER_NOT_CLASS",
        "Binding transformer can be used with complex properties only. Property '%1$s' return type is '%2$s'",
        Compiling;
    /// A mapping line read through a Binding whose property's class the binding's model unit does not hold: the class,
    /// the binding.
    BindingTransformerModelUnit = "BINDING_TRANSFORMER_MODEL_UNIT",
        "Class: %1$s should be included in modelUnit for binding: %2$s", Compiling;
    /// A milestoned association end read with no date where the association has no other milestoned end: the property
    /// (legend-engine's MilestoningDatePropagationHelper, whose sentence names businesstemporal and its businessDate
    /// whatever the class's stereotype).
    MilestonedEndNoDate = "MILESTONED_END_NO_DATE",
        concat!(
            "The property '%1$s' is milestoned with stereotypes: [ businesstemporal ] and requires date",
            " parameters: [ businessDate ]",
        ),
        Compiling;
    /// A data element that writes both embedded data and data resolvers (legend-engine's DataElementCompilerExtension,
    /// its first pass; legend-pure has no data element, so every edition holds the data rules).
    DataBoth = "DATA_BOTH", "Data element cannot have both embedded data and data resolvers", Compiling;
    /// A data element whose data is a reference to a data element.
    DataReferenceInData = "DATA_REFERENCE_IN_DATA", "Cannot use Data element reference in a Data element", Compiling;
    /// A data reference whose element is no data element (legend-engine's EmbeddedDataCompilerHelper).
    DataReferenceNotData = "DATA_REFERENCE_NOT_DATA", "Can only reference a Data element", Compiling;
    /// Relation data that writes one relation element's path twice: the path, its parts joined by ".".
    DataRelationPathTwice = "DATA_RELATION_PATH_TWICE", "Duplicated relation element path: '%1$s'", Compiling;
    /// Relational CSV data that writes one table twice: the schema and the table, joined by "." (legend-engine's
    /// RelationalEmbeddedDataCompiler).
    DataCsvTableTwice = "DATA_CSV_TABLE_TWICE", "Duplicated table name: '%1$s'", Compiling;
    /// Model store data with no model's data.
    DataModelStoreEmpty = "DATA_MODEL_STORE_EMPTY", "No data provided for Model Store", Compiling;
    /// Model store data whose instances' type is not the class written for them: the class.
    DataModelInstancesType = "DATA_MODEL_INSTANCES_TYPE",
        "Instance types does not align with associated type '%1$s'", Compiling;
    /// A store's test data whose relation element's path is not a schema and a table (legend-engine's
    /// RelationalCompilerExtension, a store paired with relation data).
    RelationElementNotSchemaTable = "RELATION_ELEMENT_NOT_SCHEMA_TABLE",
        "Each RelationElement for a database accessor must be of the form schema.table", Compiling;
    /// A database condition's schema the database and its includes do not declare: the schema, the database's name.
    MissingStoreSchema = "MISSING_STORE_SCHEMA", "The schema '%1$s' can't be found in the database '%2$s'", Compiling;
    /// A Data element's table of no rows, not even a header: the element, the table (lite's own words).
    DataTableEmpty = "DATA_TABLE_EMPTY", "the Data element %1$s fills %2$s with no rows, not even a header", Compiling;
    /// A Data element's table no Database of the model declares: the element, the table (lite's own words).
    DataTableUndeclared = "DATA_TABLE_UNDECLARED",
        "the Data element %1$s fills %2$s, which no Database of the model declares", Compiling;
    /// A Data element's table more than one Database declares: the element, the table, the Databases (lite's own).
    DataTableDeclaredTwice = "DATA_TABLE_DECLARED_TWICE",
        "the Data element %1$s fills %2$s, which more than one Database declares %3$s", Compiling;
    /// A root graph-fetch tree with two subtype trees of one class: the class as written (legend-engine's
    /// HelperValueSpecificationBuilder.buildRootGraphFetchTree, checked before the tree's class is resolved).
    GraphTreeSubtypeRepeated = "GRAPH_TREE_SUBTYPE_REPEATED",
        "There are multiple subTypeTrees having subType %1$s, Only one is allowed", Compiling;
    /// A root graph-fetch tree's subtype tree naming a property the root level names, each by its alias, else its name:
    /// that identifier (legend-engine's HelperValueSpecificationBuilder.buildRootGraphFetchTree).
    GraphTreeSubtypePropertyAtRoot = "GRAPH_TREE_SUBTYPE_PROPERTY_AT_ROOT",
        "Property \"%1$s\" is present at root level hence should not be specified at subType level", Compiling;
    /// A mapping's `include dataspace` of a data space with no default execution context: the data space
    /// (legend-engine's DataSpaceIncludedMappingHandler.resolveMapping; run on the engine runner at the pin,
    /// 2026-12-20).
    DataSpaceIncludeNoDefault = "DATA_SPACE_INCLUDE_NO_DEFAULT",
        "Dataspace %1$s has no default execution context and cannot be included as a mapping.", Compiling;
    /// A data space's default execution context that names none of its contexts: the name written, the data space
    /// (legend-engine's DataSpaceCompilerExtension, its first pass; run on the engine runner at the pin, 2026-12-20).
    /// Lite raises it where a mapping includes the data space.
    DataSpaceDefaultContextUnknown = "DATA_SPACE_DEFAULT_CONTEXT_UNKNOWN",
        "Default execution context '%1$s' does not match any existing execution contexts", Compiling;
    /// A mapping's `include dataspace` that names an element that is not a data space: its path (lite's own words:
    /// legend-engine fails with an internal ClassCastException, run on the engine runner at the pin, 2026-12-20).
    DataSpaceIncludeNotADataSpace = "DATA_SPACE_INCLUDE_NOT_A_DATA_SPACE",
        "'%1$s' is not a data space, so a mapping cannot include it as one", Compiling;
    /// A mapping's `include dataspace` of a data space, or a query asked through one, whose execution context names
    /// neither a mapping nor a mapping provider: the context, the data space (lite's own words: the grammar refuses
    /// such a context, so only a model given as JSON writes one).
    DataSpaceContextNoMapping = "DATA_SPACE_CONTEXT_NO_MAPPING",
        concat!(
            "The execution context '%1$s' of data space %2$s names no mapping and no mapping provider, so no",
            " class can be read through it",
        ),
        Compiling;
    /// A query asked through a data space, `->from(space)`, that has no default execution context: the data space
    /// (lite's own words: legend-engine declares that `from` and registers no handler for it).
    DataSpaceAskedNoDefault = "DATA_SPACE_ASKED_NO_DEFAULT",
        "The data space %1$s has no default execution context: name the one to ask through, ->from(%1$s->get('...'))",
        Compiling;
    /// A data space read at a key that none of its execution contexts has: the key, the data space (an `assert` of
    /// `meta::pure::metamodel::dataSpace::get`).
    DataSpaceKeyUnknown = "DATA_SPACE_KEY_UNKNOWN",
        "The key value provided is not present in the dataspace contexts", Running;

    // ---- THE PORT'S OWN KINDS (2026-11-30: the coordinator's condition 3 under the owner's ruling 48; register row
    // S1105): Java's CompileKind's marked block, mirrored -- refusals the port raises in legend-engine's words where
    // main raises none, each its site's literal until the merge of main at 8d6bc27c5, its bytes unchanged. Stage J
    // (2026-12-11, rulings 59-60): MISSING_TABLE, MISSING_SCHEMA, JOIN_MISSES_SOURCE_TABLE and MAIN_TABLE_UNINFERRED gone
    // with the refusals J1 undid (Java's b7aaf9065a), main's behaviour back at their sites. Stage R (2027-01-02, main
    // at e1ec68ff6f): MISSING_PROPERTY_IN_HIERARCHY is main's own kind now, the same line, and sits above in main's
    // order; five remain. ----

    /// A join a view or a mapping names that its database does not have: the join, the database's own name
    /// (lite-normalizer's mapping validation, register S1376).
    MissingJoin = "MISSING_JOIN", "Can't find join '%1$s' in database '%2$s'", Compiling;
    /// A ModelJoin body's or an XStore line's property its receiver's class does not have: the property, the class
    /// (lite-normalizer's mapping validation).
    MissingPropertyInClass = "MISSING_PROPERTY_IN_CLASS", "Can't find property '%1$s' in class '%2$s'", Compiling;
    /// An M2M class-typed property's set id no set of the closure answers to: the id (register S1395).
    MissingClassMappingId = "MISSING_CLASS_MAPPING_ID", "Can't find class mapping '%1$s'", Compiling;
    /// An enumeration mapping's value its enumeration does not declare: the value, the enumeration's path.
    MissingEnumValue = "MISSING_ENUM_VALUE", "Can't find enum value '%1$s' in enumeration '%2$s'", Compiling;
    /// A call no overload takes: the call with its arguments' types, then the candidates' sections (the typer's,
    /// Java's alone until G is ported; register S1007).
    NoMatchingFunction = "NO_MATCHING_FUNCTION", "Can't find a match for function '%1$s'.\n%2$s", Compiling;
}

/// A format's piece: text, or the operand at a 0-based index.
enum Piece<'a> {
    Text(&'a str),
    Operand(usize),
}

/// A template's pieces: `%n$s` is operand n (1-based); any other `%` is no format of the catalog's, refused as Java's
/// `String.format` refuses it (a catalog bug, never a user's input).
fn pieces(template: &str) -> Vec<Piece<'_>> {
    let mut out = Vec::new();
    let mut rest = template;
    while let Some(at) = rest.find('%') {
        if at > 0 {
            out.push(Piece::Text(&rest[..at]));
        }
        let after = &rest[at + 1..];
        let digits = after.bytes().take_while(u8::is_ascii_digit).count();
        let n: usize = after[..digits]
            .parse()
            .ok()
            .filter(|&n| n > 0 && after[digits..].starts_with("$s"))
            .unwrap_or_else(|| {
                panic!("UnknownFormatConversionException: a catalog sentence's '%' at {at} of {template:?}")
            });
        out.push(Piece::Operand(n - 1));
        rest = &after[digits + 2..];
    }
    if !rest.is_empty() {
        out.push(Piece::Text(rest));
    }
    out
}

impl CompileKind {
    /// `ErrorCode.family()`: `compile`.
    pub fn family(self) -> &'static str {
        "compile"
    }

    /// `ErrorCode.qualified()`: the family, a dot, the name.
    pub fn qualified(self) -> String {
        format!("{}.{}", self.family(), self.name())
    }

    /// `CompileKind.atRun()`: whether upstream raises the kind when the expression runs.
    pub fn at_run(self) -> bool {
        self.raised() == Raised::Running
    }

    /// `CompileKind.arity()`: the number of values the sentence names, its highest `%n$s`.
    pub fn arity(self) -> usize {
        pieces(self.template())
            .iter()
            .filter_map(|p| match p {
                Piece::Operand(i) => Some(i + 1),
                Piece::Text(_) => None,
            })
            .max()
            .unwrap_or(0)
    }

    /// `CompileKind.sentence(operands)`: `String.format(Locale.ROOT, sentence, operands)` -- each `%n$s` the n-th
    /// operand, extra operands unread. Fewer operands than the sentence names is Java's
    /// `MissingFormatArgumentException`, a raise site's bug: a panic here.
    pub fn sentence(self, operands: &[Vec<u16>]) -> Vec<u16> {
        let mut out = Vec::new();
        for p in pieces(self.template()) {
            match p {
                Piece::Text(t) => out.extend(t.encode_utf16()),
                Piece::Operand(i) => match operands.get(i) {
                    Some(v) => out.extend_from_slice(v),
                    None => panic!(
                        "MissingFormatArgumentException: Format specifier '%{}$s' ({} of {} operands)",
                        i + 1,
                        self.name(),
                        operands.len()
                    ),
                },
            }
        }
        out
    }
}

/// `com.legend.error.ErrorCode`: an error's code, in the one space every error lite raises is named in. Of its four
/// families Rust holds the one D, E and F raise, `compile` (ruling 48: ErrorKind and AssertKind stay Java; FrameKind
/// with them, see the module's head).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum ErrorCode {
    Compile(CompileKind),
}

impl ErrorCode {
    /// `name()`: the code's name within its family.
    pub fn name(self) -> &'static str {
        match self {
            ErrorCode::Compile(k) => k.name(),
        }
    }

    /// `family()`.
    pub fn family(self) -> &'static str {
        match self {
            ErrorCode::Compile(k) => k.family(),
        }
    }

    /// `qualified()`: the code's name in JSON, its family, a dot, its name.
    pub fn qualified(self) -> String {
        format!("{}.{}", self.family(), self.name())
    }

    /// `sentence(values)`: lite's sentence of the code over `values`.
    pub fn sentence(self, values: &[Vec<u16>]) -> Vec<u16> {
        match self {
            ErrorCode::Compile(k) => k.sentence(values),
        }
    }

    /// `ErrorCode.named(qualified)`: the code `qualified` names, of the families Rust holds; `None` for any other (Java
    /// refuses a name no code has by name, `IllegalArgumentException`).
    pub fn named(qualified: &str) -> Option<ErrorCode> {
        CompileKind::VALUES
            .iter()
            .find(|k| k.qualified() == qualified)
            .map(|&k| ErrorCode::Compile(k))
    }
}

impl From<CompileKind> for ErrorCode {
    fn from(k: CompileKind) -> ErrorCode {
        ErrorCode::Compile(k)
    }
}

impl fmt::Display for ErrorCode {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.qualified())
    }
}

/// `com.legend.error.ErrorRecord`: an error as data -- its code, the values it is about (each as Pure spells it), the
/// driver's `[line:col]` where it has one. No field holds prose: lite's sentence is [`ErrorRecord::sentence`]. Java's
/// fourth field, the frames, is always empty here (the module's head).
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub struct ErrorRecord {
    pub code: ErrorCode,
    pub values: Vec<Vec<u16>>,
    pub position: Option<Vec<u16>>,
}

impl ErrorRecord {
    /// `ErrorRecord.of(code, values)`: at no position, in no frame.
    pub fn of(code: impl Into<ErrorCode>, values: Vec<Vec<u16>>) -> ErrorRecord {
        ErrorRecord {
            code: code.into(),
            values,
            position: None,
        }
    }

    /// `sentence()`: the code's sentence over the values, after the position where there is one.
    pub fn sentence(&self) -> Vec<u16> {
        let own = self.code.sentence(&self.values);
        match &self.position {
            None => own,
            Some(p) => {
                let mut out = p.clone();
                out.push(u16::from(b' '));
                out.extend(own);
                out
            }
        }
    }

    /// `placed(where)`: this error at the driver's `[line:col]`.
    pub fn placed(&self, at: Vec<u16>) -> ErrorRecord {
        ErrorRecord {
            position: Some(at),
            ..self.clone()
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn u(s: &str) -> Vec<u16> {
        s.encode_utf16().collect()
    }

    #[test]
    fn every_template_is_a_format_of_operands() {
        for k in CompileKind::VALUES {
            let n = k.arity();
            let operands: Vec<Vec<u16>> = (1..=n).map(|i| u(&format!("<{i}>"))).collect();
            let s = String::from_utf16(&k.sentence(&operands)).expect("utf-16");
            assert!(!s.contains('%'), "{}: {s}", k.name());
            for i in 1..=n {
                assert!(s.contains(&format!("<{i}>")), "{} names operand {i}", k.name());
            }
        }
    }

    #[test]
    fn a_sentence_is_the_format_over_its_operands() {
        assert_eq!(
            CompileKind::Missing.sentence(&[u("type"), u("a::B")]),
            u("Can't find type 'a::B'")
        );
        assert_eq!(CompileKind::MissingProfileMember.arity(), 3);
        assert_eq!(CompileKind::WindowFrameInverted.arity(), 0);
        assert!(CompileKind::ElementAtOffset.at_run());
        assert!(!CompileKind::Missing.at_run());
        // extra operands are facts the sentence does not print
        assert_eq!(
            CompileKind::DuplicateElement.sentence(&[u("a::B"), u("unread")]),
            u("Duplicated element 'a::B'")
        );
        // a lone surrogate survives
        let lone = vec![0xD800];
        let s = CompileKind::Missing.sentence(&[u("type"), lone]);
        assert_eq!(s[s.len() - 2], 0xD800);
    }

    #[test]
    #[should_panic(expected = "MissingFormatArgumentException")]
    fn too_few_operands_is_javas_missing_format_argument() {
        CompileKind::MissingStoreTable.sentence(&[u("t"), u("s")]);
    }

    #[test]
    fn a_code_is_named_by_its_family_and_name() {
        let c = ErrorCode::from(CompileKind::MainTableUnnamed);
        assert_eq!(c.qualified(), "compile.MAIN_TABLE_UNNAMED");
        assert_eq!(ErrorCode::named("compile.MAIN_TABLE_UNNAMED"), Some(c));
        assert_eq!(ErrorCode::named("run.DIVIDE_BY_ZERO"), None);
        assert_eq!(ErrorCode::named("MAIN_TABLE_UNNAMED"), None);
    }

    #[test]
    fn a_records_sentence_follows_its_position() {
        let r = ErrorRecord::of(CompileKind::Missing, vec![u("mapping"), u("a::M")]);
        assert_eq!(r.sentence(), u("Can't find mapping 'a::M'"));
        assert_eq!(r.placed(u("[3:4]")).sentence(), u("[3:4] Can't find mapping 'a::M'"));
    }
}
