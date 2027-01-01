# Before and after PR #372: every answer that moves, from a run

**Run 2026-12-19.** Each of legend-engine's 340 compile cases (this folder's `RESULTS.md`) and 56 models written
for the rules about a mapping's sets went through two builds of lite: `main` at `f868e9387d` and PR #372's head.
Each model was asked three ways: lite's Studio compile route as text, the same route as the PMCD JSON legend-engine
wrote (the 338 cases that have one), and the model's own build (`Compiler.compileModel`). The 56 models also went
through legend-engine 4.145.0 itself. The harness is `harness/LiteDiff.java.txt`; the 56 are built from
`EngineMappingRulesTest`'s models.

- **1130 answers** on each build, of 396 models; **118 differ**, of 50 models.
- **76 go from "compiles" to "refused"**, and legend-engine refuses every one of those models.
- **None goes from "refused" to "compiles"**, and no model legend-engine compiles is newly refused.
- The other 42 are refused on both builds and change their sentence; each is legend-engine's sentence now.

Three moved answers are refused in another sentence than legend-engine's: a merge Operation given a relational
set's id (legend-engine fails on a cast inside its compiler; lite names the id), and the two models where a
relational set that names no database stands beside a Pure set with no root or two (legend-engine refuses the
shape itself, "Can't resolve from 'null' path"; lite's reader skips such a set, as on `main`, and counts it).

## The 56 models (the text route; the model's own build agrees on every row)

A row in bold moved. "The same" repeats the row above it.

### The root count

| Model | legend-engine | `main` | PR #372 |
|---|---|---|---|
| `ROOTS`: two Pure sets of a class, one starred | compiles | compiles | compiles |
| `ROOTS`, neither starred | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." | compiles | **refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..."** |
| `ROOTS`, both starred | refused: "Class 'test::A' is mapped by 2 set implementations and has 2 roots. There..." | refused: "MappingDefinition 'test::M3' contains multiple ClassMappings for class 'te..." | **refused: "Class 'test::A' is mapped by 2 set implementations and has 2 roots. There..."** |
| `ROOTS`, an included mapping's sole set unstarred | compiles | compiles | compiles |
| `MERGE`: two relational sets and the starred merge Operation | compiles | compiles | compiles |
| `MERGE`, the merge Operation unstarred | refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 0 roo..." | compiles | **refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 0 roo..."** |
| `MERGE`, the two relational sets starred, the merge Operation not | refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 2 roo..." | refused: "MappingDefinition 'surface::LastSurface' contains multiple ClassMappings f..." | **refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 2 roo..."** |
| `MERGE`, one relational set starred beside the starred merge Operation | refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 2 roo..." | compiles | **refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 2 roo..."** |
| a relational set of a class beside its starred ServiceStore set | compiles | compiles | compiles |
| the same, both starred | refused: "Class 'p::Firm' is mapped by 2 set implementations and has 2 roots. There..." | compiles | **refused: "Class 'p::Firm' is mapped by 2 set implementations and has 2 roots. There..."** |
| the same, neither starred | refused: "Class 'p::Firm' is mapped by 2 set implementations and has 0 roots. There..." | compiles | **refused: "Class 'p::Firm' is mapped by 2 set implementations and has 0 roots. There..."** |
| the same, the relational set starred | compiles | compiles | compiles |
| a starred relational set that names no database, beside a Pure set | refused: "Can't resolve from 'null' path" | compiles | compiles |
| the same, neither starred | refused: "Can't resolve from 'null' path" | compiles | **refused: "Class 'model::Person' is mapped by 2 set implementations and has 0 roots...."** |
| the same, both starred | refused: "Can't resolve from 'null' path" | compiles | **refused: "Class 'model::Person' is mapped by 2 set implementations and has 2 roots...."** |
| the same, the Pure set starred | refused: "Can't resolve from 'null' path" | compiles | compiles |
| a class's one set, a ServiceStore set, unstarred | compiles | compiles | compiles |

### A class mapping id taken twice

| Model | legend-engine | `main` | PR #372 |
|---|---|---|---|
| a relational set and another class's ServiceStore set with one id | refused: "Duplicated class mappings found with ID 'per' in mapping 'p::M'" | compiles | **refused: "Duplicated class mappings found with ID 'per' in mapping 'p::M'"** |
| two relational sets of two classes with one id | refused: "Duplicated class mappings found with ID 'per' in mapping 'p::M'" | refused: "MappingDefinition 'p::M': set id 'per' is used by class mappings of both '..." | **refused: "Duplicated class mappings found with ID 'per' in mapping 'p::M'"** |
| a relational set and a ServiceStore set of one class with one id | refused: "Duplicated class mappings found with ID 'firm' in mapping 'p::M'" | compiles | **refused: "Duplicated class mappings found with ID 'firm' in mapping 'p::M'"** |
| `MERGE`, the merge Operation given a relational set's id | refused: "class org.finos.legend.pure.generated.Root_meta_relational_mapping_RootRel..." | compiles | **refused: "Duplicated class mappings found with ID 'mgA' in mapping 'surface::LastSur..."** |
| a relational set whose id an included mapping's ServiceStore set has | refused: "Duplicated class mappings found with ID 'per' in mapping 'p::M'" | compiles | **refused: "Duplicated class mappings found with ID 'per' in mapping 'p::M'"** |
| a Pure set whose id an included mapping's Pure set of another class has | refused: "Duplicated class mappings found with ID '1' in mapping 'test::M3'" | refused: "Duplicated class mappings found with ID '1' in mapping 'test::M3'" | refused: "Duplicated class mappings found with ID '1' in mapping 'test::M3'" |

### Where lite's index cannot hold the mapping (two roots, or an id twice, among the sets it keeps)

| Model | legend-engine | `main` | PR #372 |
|---|---|---|---|
| two relational sets of a class, both starred, no other set | refused: "Class 'surface::MergeTgt' is mapped by 2 set implementations and has 2 roo..." | refused: "MappingDefinition 'surface::LastSurface' contains multiple ClassMappings f..." | **refused: "Class 'surface::MergeTgt' is mapped by 2 set implementations and has 2 roo..."** |
| two relational sets of a class with one id, neither starred | refused: "Class 'surface::MergeTgt' is mapped by 2 set implementations and has 0 roo..." | refused: "MappingDefinition 'surface::LastSurface' contains multiple ClassMappings f..." | **refused: "Class 'surface::MergeTgt' is mapped by 2 set implementations and has 0 roo..."** |
| the same, both starred | refused: "Class 'surface::MergeTgt' is mapped by 2 set implementations and has 2 roo..." | refused: "MappingDefinition 'surface::LastSurface' contains multiple ClassMappings f..." | **refused: "Class 'surface::MergeTgt' is mapped by 2 set implementations and has 2 roo..."** |
| the same, one starred | refused: "Duplicated class mappings found with ID 'mgA' in mapping 'surface::LastSur..." | refused: "MappingDefinition 'surface::LastSurface' contains multiple ClassMappings f..." | **refused: "Duplicated class mappings found with ID 'mgA' in mapping 'surface::LastSur..."** |
| the same, neither starred, beside the starred merge Operation | refused: "Duplicated class mappings found with ID 'mgA' in mapping 'surface::LastSur..." | refused: "MappingDefinition 'surface::LastSurface' contains multiple ClassMappings f..." | **refused: "Duplicated class mappings found with ID 'mgA' in mapping 'surface::LastSur..."** |
| the same, one starred, beside the unstarred merge Operation | refused: "Duplicated class mappings found with ID 'mgA' in mapping 'surface::LastSur..." | refused: "MappingDefinition 'surface::LastSurface' contains multiple ClassMappings f..." | **refused: "Duplicated class mappings found with ID 'mgA' in mapping 'surface::LastSur..."** |
| the same, one starred, beside the starred merge Operation | refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 2 roo..." | refused: "MappingDefinition 'surface::LastSurface' contains multiple ClassMappings f..." | **refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 2 roo..."** |
| the same, both starred, beside the unstarred merge Operation | refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 2 roo..." | refused: "MappingDefinition 'surface::LastSurface' contains multiple ClassMappings f..." | **refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 2 roo..."** |
| the same, both starred, beside the starred merge Operation | refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 3 roo..." | refused: "MappingDefinition 'surface::LastSurface' contains multiple ClassMappings f..." | **refused: "Class 'surface::MergeTgt' is mapped by 3 set implementations and has 3 roo..."** |

### The set lite adds for a runtime's JSON connection (no set of the mapping, to upstream)

| Model | legend-engine | `main` | PR #372 |
|---|---|---|---|
| a class's unnamed ServiceStore set, no runtime | compiles | compiles | compiles |
| the same, and a runtime binding the class through a JSON connection | compiles | compiles | compiles |
| the same, the ServiceStore set named | compiles | compiles | compiles |
| the unnamed ServiceStore set in an included mapping, the JSON connection on the includer | compiles | compiles | compiles |
| a class's own Pure set, and the JSON connection | compiles | compiles | compiles |
| a class the mapping does not map, and the JSON connection | compiles | compiles | compiles |
| an included mapping's unnamed Pure set of the class, the JSON connection on the includer | compiles | refused: "Duplicated class mappings found with ID 'p_Firm' in mapping 'p::M'" | refused: "Duplicated class mappings found with ID 'p_Firm' in mapping 'p::M'" |
| another class's relational set named as the class's default id, and the JSON connection | compiles | refused: "Duplicated class mappings found with ID 'p_Firm' in mapping 'p::M'" | refused: "Duplicated class mappings found with ID 'p_Firm' in mapping 'p::M'" |
| a runtime listing a mapping and its include, the JSON connection binding a class neither maps | compiles | refused: "Duplicated class mappings found with ID 'p_Firm' in mapping 'p::M'" | refused: "Duplicated class mappings found with ID 'p_Firm' in mapping 'p::M'" |
| an XStore line naming the added set's id | refused: "Can't find class mapping 'p_Firm' in mapping 'p::M'" | compiles | **refused: "Can't find class mapping 'p_Firm' in mapping 'p::M'"** |

### An XStore line's set ids

| Model | legend-engine | `main` | PR #372 |
|---|---|---|---|
| an XStore line naming a relational set and a ServiceStore set | compiles | compiles | compiles |
| the same, one id unknown | refused: "Can't find class mapping 'nope' in mapping 'p::M'" | compiles | **refused: "Can't find class mapping 'nope' in mapping 'p::M'"** |
| `XSTORE`: the engine test's model | compiles | compiles | compiles |
| `XSTORE`, one id unknown | refused: "Can't find class mapping 'p1' in mapping 'test::crossPropertyMappingWithLo..." | compiles | **refused: "Can't find class mapping 'p1' in mapping 'test::crossPropertyMappingWithLo..."** |
| an XStore line naming two sets of an included mapping | compiles | compiles | compiles |

### Enumeration mappings

| Model | legend-engine | `main` | PR #372 |
|---|---|---|---|
| `ENUMERATION_IDS`: distinct ids across includes | compiles | compiles | compiles |
| `ENUMERATION_IDS`, a mapping's own two with the default id | refused: "Duplicated enumeration mappings found with ID 'test_B' in mapping 'test::M..." | compiles | **refused: "Duplicated enumeration mappings found with ID 'test_B' in mapping 'test::M..."** |
| `ENUMERATION_IDS`, an id an included mapping has | refused: "Duplicated enumeration mappings found with ID '2' in mapping 'test::M3'" | compiles | **refused: "Duplicated enumeration mappings found with ID '2' in mapping 'test::M3'"** |
| an M2M property through an included mapping's enumeration mapping | compiles | compiles | compiles |
| the same, the include removed | refused: "Can't find enumeration mapping 'model_IncType2'" | compiles | **refused: "Can't find enumeration mapping 'model_IncType2'"** |
| `SOURCE_VALUES`: text source values | compiles | compiles | compiles |
| `SOURCE_VALUES`, a text and a whole number | refused: "Only one type of source value (integer, string or an enum) is allowed for..." | compiles | **refused: "Only one type of source value (integer, string or an enum) is allowed for..."** |
| `SOURCE_VALUES`, another enumeration's value and a text | refused: "Only one type of source value (integer, string or an enum) is allowed for..." | compiles | **refused: "Only one type of source value (integer, string or an enum) is allowed for..."** |
| `SOURCE_VALUES`, a whole number and another enumeration's value | refused: "Only one type of source value (integer, string or an enum) is allowed for..." | compiles | **refused: "Only one type of source value (integer, string or an enum) is allowed for..."** |

What the tables show beside the moves, each as on `main`:

- **Three models legend-engine compiles are refused, on `main` and here:** the set lite adds for a JSON connection
  takes the class's default id, and where a set the model keeps has that id (an included mapping's unnamed set of
  the class, another class's set named so, the same added set in a mapping and its include) lite's index cannot
  hold both. The sentence is the duplicate id's, of a mapping that writes the id once.
- **A relational set that names no database** compiles where it is beside its class's root or is that root;
  legend-engine refuses the shape itself.

## legend-engine's own cases whose answer moves

| Case | Its test, and call | legend-engine | `main` | PR #372 |
|---|---|---|---|---|
| 0138 | `testClassMappingsRootsCount`, 1 | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." | compiles | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." |
| 0139 | `testClassMappingsRootsCount`, 2 | refused: "Class 'test::A' is mapped by 2 set implementations and has 2 roots. There..." | refused: "MappingDefinition 'test::M3' contains multiple ClassMappings for class 'te..." | refused: "Class 'test::A' is mapped by 2 set implementations and has 2 roots. There..." |
| 0156 | `testCrossStoreMappingWithLocalProperties`, 1 | refused: "Can't find class mapping 'p1' in mapping 'test::crossPropertyMappingWithLo..." | compiles | refused: "Can't find class mapping 'p1' in mapping 'test::crossPropertyMappingWithLo..." |
| 0157 | `testCrossStoreMappingWithLocalProperties`, 2 | refused: "Can't find class mapping 'f1' in mapping 'test::crossPropertyMappingWithLo..." | compiles | refused: "Can't find class mapping 'f1' in mapping 'test::crossPropertyMappingWithLo..." |
| 0250 | `testDuplicatedClassMappingIds`, 1 | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." | refused: "MappingDefinition 'test::M3' contains multiple ClassMappings for class 'te..." | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." |
| 0251 | `testDuplicatedClassMappingIds`, 2 | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." | refused: "Duplicated class mappings found with ID 'test_A' in mapping 'test::M3'" | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." |
| 0252 | `testDuplicatedClassMappingIds`, 3 | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." | refused: "Duplicated class mappings found with ID '2' in mapping 'test::M3'" | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." |
| 0253 | `testDuplicatedClassMappingIds`, 4 | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." | refused: "Duplicated class mappings found with ID '1' in mapping 'test::M3'" | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." |
| 0254 | `testDuplicatedClassMappingIds`, 5 | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." | refused: "Duplicated class mappings found with ID '1' in mapping 'test::M3'" | refused: "Class 'test::A' is mapped by 2 set implementations and has 0 roots. There..." |
| 0256 | `testDuplicatedEnumerationMappingIds`, 1 | refused: "Duplicated enumeration mappings found with ID 'test_B' in mapping 'test::M..." | compiles | refused: "Duplicated enumeration mappings found with ID 'test_B' in mapping 'test::M..." |
| 0257 | `testDuplicatedEnumerationMappingIds`, 2 | refused: "Duplicated enumeration mappings found with ID 'test_B' in mapping 'test::M..." | compiles | refused: "Duplicated enumeration mappings found with ID 'test_B' in mapping 'test::M..." |
| 0258 | `testDuplicatedEnumerationMappingIds`, 3 | refused: "Duplicated enumeration mappings found with ID '2' in mapping 'test::M3'" | compiles | refused: "Duplicated enumeration mappings found with ID '2' in mapping 'test::M3'" |
| 0259 | `testDuplicatedEnumerationMappingIds`, 4 | refused: "Duplicated enumeration mappings found with ID '1' in mapping 'test::M3'" | compiles | refused: "Duplicated enumeration mappings found with ID '1' in mapping 'test::M3'" |
| 0260 | `testDuplicatedEnumerationMappingIds`, 5 | refused: "Duplicated enumeration mappings found with ID '1' in mapping 'test::M3'" | compiles | refused: "Duplicated enumeration mappings found with ID '1' in mapping 'test::M3'" |
| 0268 | `testEnumerationMappingMixedSourceValueType`, 1 | refused: "Only one type of source value (integer, string or an enum) is allowed for..." | compiles | refused: "Only one type of source value (integer, string or an enum) is allowed for..." |
| 0269 | `testEnumerationMappingMixedSourceValueType`, 2 | refused: "Only one type of source value (integer, string or an enum) is allowed for..." | compiles | refused: "Only one type of source value (integer, string or an enum) is allowed for..." |
| 0270 | `testEnumerationMappingMixedSourceValueType`, 3 | refused: "Only one type of source value (integer, string or an enum) is allowed for..." | compiles | refused: "Only one type of source value (integer, string or an enum) is allowed for..." |
| 0277 | `testMappingIncludes`, 2 | refused: "Can't find enumeration mapping 'model_IncType2'" | compiles | refused: "Can't find enumeration mapping 'model_IncType2'" |

Each row holds for the text, the JSON and the model's own build, and each of lite's sentences is legend-engine's
whole sentence. Cases 0250 to 0254 (`testDuplicatedClassMappingIds`) were refused on `main` for the id;
legend-engine refuses them first for the root count, and so does lite now.
