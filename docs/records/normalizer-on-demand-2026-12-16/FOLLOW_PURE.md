# What each compiler checks in a mapping, and what the checks cost (2026-12-18)

The evidence for the design's amendment of 2026-12-18 ("the compile route checks what legend-pure checks"). Measured in
a 4-core cloud container; the scratch harnesses are quoted here, never committed as targets.

## 1. Thirty-two broken mappings, three compilers

One clean model (a relational mapping of two classes with a join, a filter and an enumeration mapping; an M2M mapping)
and 32 copies with one mistake each: `probes/three-compilers/` (`00_clean.pure` compiles on all three). Each file is a
whole model all three parse.

- **legend-pure 5.99.0**: its own compiler (`PureRuntime`, the pinned `@maven_upstream` jars `//tools/reference`
  links), each file an in-memory source compiled, then deleted (the program below, a scratch `legend_java_binary`
  beside `compile_all_bench` with the same jars).
- **legend-engine 4.145.0**: `bazel-bin/tools/engine-runner/testable <file>` (parse and compile).
- **lite**, `main` at `8bc16670`: the pure/v1 compile route (`compilation/compile`, the model as text).

| probe | the mistake | legend-pure | legend-engine | lite |
|---|---|---|---|---|
| `n1_unknown_column` | a column the table does not have | refused: The column 'NAMEX' can't be found in the table 'PERSON' | refused: Can't find column 'NAMEX' | refused: Can't find column 'NAMEX' |
| `n2_unknown_table` | a main table the database does not have | refused: The table 'PERSONX' can't be found in the schema 'default' in the database 'DB' | refused: Error in 'w::M': Can't find table 'PERSONX' in schema 'default' and database 'DB' | refused: Can't find table 'PERSONX' |
| `n3_unknown_join` | a join the database does not have | refused: The join 'NoJoin' has not been found in the database 'DB' | refused: Can't find join 'NoJoin' in database 'DB' | refused: Join 'NoJoin' not found in db 'w::DB'; PM='firm', mapping=w::M |
| `n4_unknown_property` | a property the class does not have | refused: The property 'nome' is unknown in the Element 'w::Person' | refused: Can't find property 'nome' in [Person, Any] | refused: PropertyMapping 'nome' references property not declared on class 'w::Person'; mapping=w::M |
| `n5_unknown_enum_mapping` | an enumeration mapping the mapping does not have | refused: The transformer 'KX' is unknown or is not of type EnumerationMapping in the Mapping 'w::M' for property kind | refused: Error in 'w::M': Can't find enumeration mapping 'KX' | refused: enum-mapped property 'kind' references unknown enum mapping 'KX'; mapping=w::M |
| `n6_unknown_class` | a mapped class the model does not have | refused: w::Nobody has not been defined! | refused: Can't find class 'w::Nobody' | refused: Unknown type: 'w::Nobody' is not a known primitive, class, or enum |
| `n7_unknown_filter` | a filter the database does not have | refused: The filter 'NoFilter' has not been found. | refused: Can't find filter 'NoFilter' in database 'DB' | refused: ~filter 'NoFilter' not found in db 'w::DB'; class=w::Person, mapping=w::M |
| `n8_unknown_enum_value` | an enumeration mapping of a value the enumeration does not have | refused: The enum value 'Z' can't be found in the enumeration w::Kind | refused: Error in 'w::M': Can't find enum value 'Z' in enumeration 'w::Kind' | refused: EnumerationMapping 'KM' maps value 'Z' which enumeration 'w::Kind' does not declare |
| `t1_varchar_to_date` | a VARCHAR column for a StrictDate property | compiles | compiles | refused: property 'born' of 'w::Person': expected StrictDate, got String |
| `t2_int_to_string` | an INTEGER column for a String property | compiles | compiles | compiles |
| `t2b_varchar_to_int` | a VARCHAR column for an Integer property | compiles | compiles | compiles |
| `t3_multiplicity` | a String[1..*] property mapped to one column | compiles | compiles | refused: property 'nicks' of 'w::Person' declares multiplicity Bounded[lower=1, upper=null] but the value has Bounded[lower=0,… |
| `t4_class_to_column` | a class-typed property mapped to a column | refused: Mapping Error! The target type:'Firm(14937341) instanceOf Class' is not a data type but the relationalOperation is no… | compiles | refused: property 'firm' of 'w::Person': expected w::Firm, got Integer |
| `t5_primitive_to_join` | a primitive property mapped to a bare join | refused: Mapping error: The property 'name' returns a data type. However it's mapped to a Join. | compiles | refused: property 'name' of 'w::Person': expected String, got (ID:Integer[1], LEGAL:String[0..1]) |
| `t6_formula_wrong_type` | an Integer formula for a String property | compiles | compiles | refused: property 'name' of 'w::Person': expected String, got Integer |
| `t7_formula_unknown_fn` | a formula calling a function nothing defines | compiles | compiles | refused: unknown function 'noSuchFn' ? no function of this name in the native or user catalog (unported platform function, or… |
| `t8_join_mixed_types` | a join comparing a VARCHAR column with an INTEGER column | compiles | compiles | compiles |
| `t9_join_unknown_fn` | a join calling a function nothing defines | compiles | compiles | refused: unknown function 'noSuchFn' ? no function of this name in the native or user catalog (unported platform function, or… |
| `t9b_join_unknown_column` | a join naming a column its table does not have | refused: The column 'FIRM_IDX' can't be found in the table 'PERSON' | refused: Can't find column 'FIRM_IDX' | refused: The column 'FIRM_IDX' can't be found in the table 'PERSON' |
| `t10_filter_not_boolean` | a store filter whose condition is not Boolean | refused: expected: one of {'is null', 'is not null', '<>', '=', '!=', '<', '<=', '>', '>='} found: ')' | refused: Error in 'w::DB': class org.finos.legend.pure.generated.Root_meta_relational_metamodel_TableAliasColumn_Impl cannot b… | refused: expected Boolean, got Integer |
| `t10b_filter_unknown_fn` | a store filter calling a function nothing defines | compiles | compiles | refused: unknown function 'noSuchFn' ? no function of this name in the native or user catalog (unported platform function, or… |
| `t11_join_not_connected` | a join that does not touch the set's table | refused: Mapping error: the join [DB]@Other does not contain the source table [DB]PERSON | refused: Mapping error: the join Other does not contain the source table PERSON | compiles |
| `t12_enum_on_int_column` | an enumeration mapping of text values read from an INTEGER column | compiles | compiles | compiles |
| `m2_m2m_wrong_type` | M2M: an Integer value for a String property | refused: Type Error: 'Integer' not a subtype of 'String' | refused: Error in class mapping 'w::M2' for property 'name' - Type error: 'Integer' is not in the class hierarchy of 'String' | refused: property 'name' of 'w::Tgt': expected String, got Integer |
| `m3_m2m_multiplicity` | M2M: a [0..1] value for a [1] property | refused: Multiplicity Error: The property 'name' has a multiplicity range of [1] when the given expression has a multiplicity… | refused: Error in class mapping 'w::M2' for property 'name' - Multiplicity error: [1] doesn't subsume [0..1] | refused: property 'name' of 'w::Tgt' declares multiplicity Bounded[lower=1, upper=1] but the value has Bounded[lower=0, upper=… |
| `m4_m2m_unknown_fn` | M2M: a transform calling a function nothing defines | refused: The system can't find a match for the function: noSuchFn(_:String[1]) | refused: Function does not exist 'noSuchFn(String[1])' | refused: unknown function 'noSuchFn' ? no function of this name in the native or user catalog (unported platform function, or… |
| `m5_m2m_filter_not_boolean` | M2M: a filter that is not Boolean | refused: A filter should be a Boolean expression | compiles | refused: expected Boolean, got String |
| `m6_m2m_unknown_src` | M2M: a source class the model does not have | refused: w::Nope has not been defined! | refused: Can't find type 'w::Nope' | refused: 'w::Nope' is not a known class, mapping, runtime, connection, or database |
| `m7_m2m_unknown_src_property` | M2M: a source property the class does not have | refused: Can't find the property 'nome' in the class w::Src | refused: Can't find property 'nome' in class 'w::Src' | refused: class w::Src has no property 'nome' |
| `s1_two_roots` | two root sets for one class | refused: The class 'Firm' is mapped by 2 set implementations and has 2 roots. There should be exactly one root set implementat… | refused: Class 'w::Firm' is mapped by 2 set implementations and has 2 roots. There should be exactly one root set implementati… | refused: MappingDefinition 'w::M' contains multiple ClassMappings for class 'w::Firm'. Each MappingDefinition may map a given… |
| `s2_property_twice` | one property mapped twice in a set | refused: Duplicate mappings found for the property 'legal' (targetId: ?) in the mapping for class Firm, the property should ha… | compiles | compiles |
| `s3_duplicate_set_id` | two sets with one id | refused: Duplicate mapping found with id: 'x' in mapping w::M | refused: Duplicated class mappings found with ID 'x' in mapping 'w::M' | refused: MappingDefinition 'w::M' contains multiple ClassMappings for class 'w::Firm'. Each MappingDefinition may map a given… |

Read together:

- **Names and structure: all three refuse** an unknown table, column, join, filter, class, property, enumeration
  mapping or enumeration value, two roots, and a set id used twice.
- **M2M: all three type-check it** (a wrong type, a wrong multiplicity, an unknown function, an unknown source class or
  property). legend-engine alone lets a non-Boolean M2M filter through.
- **Relational: neither upstream type-checks it.** Both compile a VARCHAR column for a StrictDate property, a
  `String[1..*]` property on one column, an Integer formula for a String property, and an unknown function in a
  formula, a join or a filter. lite refuses all four: they are found only by typing the set's function.
- **Two shapes legend-pure refuses without typing**, and lite finds by typing: a class-typed property on a column, a
  primitive property on a bare join. legend-engine compiles both (its source raises a warning).
- **lite is looser twice:** a join that does not touch the set's table (both upstreams refuse), and a property mapped
  twice in a set (legend-pure refuses).
- **A store filter that is not a condition:** all three refuse, each its own way: legend-pure's parser, a cast failure
  in legend-engine, lite's typer.
- **Nobody refuses** an INTEGER column for a String property or a VARCHAR column for an Integer property, a join
  comparing a VARCHAR column with an INTEGER one, or a text enumeration mapping read from an INTEGER column.

What the sources say (read by two research agents over the pinned trees, 2026-12-18; their reports agree with every
run above, and their line numbers were not each re-read):

- **legend-pure**: the mapping grammar's validators (`MappingValidator`, `PureInstanceSetImplementationValidator`) and
  the relational grammar's (`RelationalInstanceSetImplementationValidator`,
  `RelationalAssociationImplementationValidator`, `JoinTreeNodeValidation`), with `DatabaseProcessor` for a store. No
  code compares a column's data type or a relational value's multiplicity with a property; a dyna function's name is
  stored as written. An M2M transform goes through the M3 type inference, then "Type Error: ... not a subtype of ...",
  "Multiplicity Error: ...", "A filter should be a Boolean expression". Structure: the join chain from the set's table
  ("Mapping error: the join ... does not contain the source table ..."), a class-typed property on a column, a
  primitive property on a join, a property mapped twice, the root count, set ids.
- **legend-engine**: `HelperRelationalBuilder` resolves names and builds the operations; every check of
  `RelationalValidator` is a warning (`useWarning = true`); the one hard structural error on joins is the first hop
  touching the main table (`HelperRelationalBuilder.java:1946`). M2M: `ClassMappingThirdPassBuilder` (type, lenient)
  and `HelperModelBuilder.checkMultiplicityCompatibility` (multiplicity), both errors.

```java
import org.finos.legend.pure.m3.serialization.filesystem.repository.CodeRepositoryProviderHelper;
import org.finos.legend.pure.m3.serialization.filesystem.usercodestorage.classpath.ClassLoaderCodeStorage;
import org.finos.legend.pure.m3.serialization.filesystem.usercodestorage.composite.CompositeCodeStorage;
import org.finos.legend.pure.m3.serialization.runtime.PureRuntime;
import org.finos.legend.pure.m3.serialization.runtime.PureRuntimeBuilder;
import org.finos.legend.pure.m4.exception.PureException;

import java.nio.file.Files;
import java.nio.file.Path;

/** SCRATCH (never committed): legend-pure's own compiler over each probe file, one at a time. */
public final class PureProbe {
    public static void main(String[] args) throws Exception {
        PureRuntime runtime = new PureRuntimeBuilder(new CompositeCodeStorage(
                new ClassLoaderCodeStorage(CodeRepositoryProviderHelper.findCodeRepositories()))).build();
        runtime.loadAndCompileCore();
        runtime.loadAndCompileSystem();
        int n = 0;
        for (String a : args) {
            Path p = Path.of(a);
            String id = "probe" + (n++) + ".pure";
            String verdict;
            try {
                runtime.createInMemorySource(id, Files.readString(p));
                runtime.compile();
                verdict = "COMPILES";
            } catch (PureException e) {
                verdict = "REFUSED " + e.getClass().getSimpleName() + ": " + String.valueOf(e.getInfo()).replace('\n', ' ');
            } catch (RuntimeException e) {
                verdict = "REFUSED " + e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).replace('\n', ' ');
            }
            System.out.println("PURE\t" + p.getFileName() + "\t" + verdict);
            try {
                runtime.delete(id);
                runtime.compile();
            } catch (RuntimeException e) {
                System.out.println("PURE\t" + p.getFileName() + "\tCLEANUP FAILED " + e.getMessage());
                return;
            }
        }
    }
}
```

## 2. The ladder: what each kind of check costs lite

PR #334's head (`3dbc31a1`), with a scratch switch turning each kind of piece its check typed on in turn. The compile
route (PMCD), the benchmark model (55 mappings, 892 relational sets, 1,114 joins, no M2M set, no formula), the JVM, one
process a rung, 60 runs, the warm median, two passes.

| Mapping type-checks on the compile route | pass 1 | pass 2 | against `main` |
|---|---|---|---|
| none: names and structure, as the record checks them | 132 ms | 130 ms | 2.3x |
| + store filters (187 pieces) | 141 ms | 137 ms | 2.2x |
| + association functions (455) | 149 ms | 150 ms | 2.0x |
| + each set's join chains (863 pieces) | 191 ms | 187 ms | 1.6x |
| + the 102 sets PR #334 typed whole (its head) | 233 ms | 252 ms | 1.2x |
| every set's function typed (what `main` does, without the index) | 295 ms | 304 ms | 1.0x |
| `main` at `8bc16670` | 289 ms | 309 ms | |

Under a profiler (JFR, 1 ms samples), the mapping work at "every set's function" is 70 ms of CPU a run: 27 ms writing
the functions, 41 ms typing them. No rung is cheap for what it checks: a piece is written as Pure, its names resolved,
typed by the general typer and thrown away, tens of microseconds each. Garbage collection is about 5% of a run.

## 3. The compile route with no relational set typed

The same switch at "none" on `3dbc31a1`, against `main` (`8bc16670`). All five routes answer byte for byte the same on
the benchmark model. The four structural rules the design adds to the record are not in these numbers.

- **JVM** (above): compile (PMCD) 299 to 131 ms, 2.3x; compile (text) about 365 to 190 ms.
- **Node** (wasm, `paired.mjs`, 10 pairs, A = `main`, B = the build):

```
compile JSON (PMCD)      A median  1237  B median   488  median of A/B per pair 2.503  (B faster in 10/10)
compile text             A median  1291  B median   560  median of A/B per pair 2.289  (B faster in 10/10)
jsonToGrammar/model      A median   274  B median   279  median of A/B per pair 0.988  (B faster in 4/10)
lambdaReturnType JSON    A median   336  B median   335  median of A/B per pair 1.019  (B faster in 7/10)
lambdaRelationType JSON  A median   343  B median   336  median of A/B per pair 1.022  (B faster in 6/10)
```

- **Chromium** (wasm, `chrome-paired.mjs`, 10 pairs):

```
Chromium 158.0.8127.88
compile JSON (PMCD)      A median   952  B median   385  median of A/B per pair 2.491  (B faster in 10/10)
compile text             A median   961  B median   421  median of A/B per pair 2.283  (B faster in 10/10)
jsonToGrammar/model      A median   213  B median   215  median of A/B per pair 0.996  (B faster in 4/10)
lambdaReturnType JSON    A median   255  B median   248  median of A/B per pair 1.008  (B faster in 5/10)
lambdaRelationType JSON  A median   259  B median   256  median of A/B per pair 1.019  (B faster in 6/10)
```

### On the build as it is: `bc2fe51d`, the structural rules in

The same harness, against `main` (`8bc16670`), after the first audit's fixes. All five routes answer byte for byte
as `main` on the benchmark model.

- **JVM** (three passes, warm medians): compile (PMCD) 293, 274, 293 ms to 129, 131, 140 ms, 2.2x; compile (text) 352,
  368, 381 ms to 218, 189, 187 ms, 1.9x; lambdaReturnType 102, 99, 102 ms to 106, 109, 104 ms; lambdaRelationType 109,
  104, 132 ms to 105, 111, 106 ms. The M2M model: compile 152 and 151 ms to 153 and 152 ms.
- **Node** (wasm, `paired.mjs`, 10 pairs, A = `main`, B = the build; the re-audit shared the machine):

```
compile JSON (PMCD)      A median  1354  B median   605  median of A/B per pair 2.257  (B faster in 10/10)
compile text             A median  1412  B median   616  median of A/B per pair 2.278  (B faster in 10/10)
jsonToGrammar/model      A median   274  B median   265  median of A/B per pair 1.019  (B faster in 8/10)
lambdaReturnType JSON    A median   329  B median   341  median of A/B per pair 0.968  (B faster in 2/10)
lambdaRelationType JSON  A median   329  B median   335  median of A/B per pair 0.990  (B faster in 4/10)
```

- **Chromium** (wasm, `chrome-paired.mjs`, 16 pairs; a first run of 10 pairs beside the re-audit gave the same
  compile ratios and lambdaReturnType at 0.93, which this run does not repeat):

```
Chromium 158.0.8127.88
compile JSON (PMCD)      A median   928  B median   373  median of A/B per pair 2.445  (B faster in 16/16)
compile text             A median   979  B median   451  median of A/B per pair 2.219  (B faster in 16/16)
jsonToGrammar/model      A median   193  B median   192  median of A/B per pair 1.005  (B faster in 8/16)
lambdaReturnType JSON    A median   237  B median   241  median of A/B per pair 0.992  (B faster in 8/16)
lambdaRelationType JSON  A median   254  B median   254  median of A/B per pair 1.000  (B faster in 8/16)
```

### After the two audits' fixes, and the per-line pass trimmed: `5c6f2c5e`

The user, 2026-12-18: "If we are making changes we have to compare timings of lite jvm and wasm again to make sure
we don't lose the speed". Measured again on the PR's head, against `main` (`8bc16670`). All five routes answer byte
for byte as `main`.

- **JVM** (two passes, warm medians): compile (PMCD) 302 and 281 ms to 135 and 133 ms, 2.2x; compile (text) 358 and
  374 ms to 197 and 185 ms, 1.9x; lambdaReturnType 107 and 105 ms to 99 and 108 ms; lambdaRelationType 103 and 103 ms
  to 102 and 101 ms. The M2M model: compile 174 ms to 156 ms, text 167 ms to 159 ms (unchanged; one pass).
- **Node** (wasm, 40 pairs, the five routes in turn, A = `main`, B = the build):

```
compile JSON (PMCD)      A median  1274  B median   507  median of A/B per pair 2.497  (B faster in 40/40)
compile text             A median  1355  B median   596  median of A/B per pair 2.299  (B faster in 40/40)
jsonToGrammar/model      A median   285  B median   285  median of A/B per pair 0.989  (B faster in 16/40)
lambdaReturnType JSON    A median   385  B median   387  median of A/B per pair 1.005  (B faster in 21/40)
lambdaRelationType JSON  A median   357  B median   363  median of A/B per pair 0.984  (B faster in 19/40)
```

- **Chromium** (wasm, 16 pairs):

```
Chromium 158.0.8127.88
compile JSON (PMCD)      A median   937  B median   369  median of A/B per pair 2.539  (B faster in 16/16)
compile text             A median  1036  B median   436  median of A/B per pair 2.296  (B faster in 16/16)
jsonToGrammar/model      A median   290  B median   263  median of A/B per pair 1.094  (B faster in 13/16)
lambdaReturnType JSON    A median   288  B median   287  median of A/B per pair 1.029  (B faster in 10/16)
lambdaRelationType JSON  A median   263  B median   273  median of A/B per pair 0.962  (B faster in 5/16)
```

**What the structure rules cost the other routes.** They run for every property mapping (about 12,000 in the
benchmark model) on every route. A module built with them switched off (never committed) ran the two type routes
about 1% faster than `09699794` in Node (lambdaReturnType 0.989 and 0.980, lambdaRelationType 0.989 and 1.019, 40
pairs a run); a JFR profile of lambdaReturnType on the JVM put them at 0.3% of the route. Two commits trimmed the
pass (`010696948d`: one lookup for a primitive's type, one map for a mapping's sets, a set's id built only where a
property has two lines; `5c6f2c5e`: a primitive's line settled by plain type tests, before the pattern switches).
Against the rules switched off, `5c6f2c5e` reads 0.993 (lambdaReturnType) and 0.983 (lambdaRelationType). A run's
noise is of that size: jsonToGrammar, whose code no commit here touches, reads 0.989 in Node and 1.094 in Chromium
above. So the type routes show no loss this harness can measure, and at most about 1%. Which of the two commits
mattered is not shown: paired directly, they read within 1% of each other.

**The join fix** (a join's refusal on the properties that read it; `6d7d0e41` when measured, on a branch of its
own), paired directly against `09699794`: compile 1.00 in Chromium and 1.02 in Node, the type routes 0.99 and 1.00
(three runs of 20 pairs). It cost nothing measured. It is not in the PR: section 9.

**Next, found by the same profile:** the record's lookup of a property's type by a scan of its class's properties
(`KnowledgeLayer.propertyType`) is 1.6% of lambdaReturnType on the JVM, on `main` as here.

## 4. M2M, and legend-engine on both models

A generated M2M model (the generator below: 30 mappings of 30 `Pure` sets, 900 sets, 11,700 property mappings, 863 KB
of text, 9.9 MB of PMCD; it compiles clean on lite and on legend-engine). The JVM, warm medians.

| | legend-engine 4.145.0 | lite, `main` | lite, M2M sets typed and no relational set | lite, no set typed |
|---|---|---|---|---|
| M2M model: parse the text | 1,657 ms | | | |
| M2M model: compile | 156 ms | | | |
| M2M model: text to verdict | 1,813 ms | 154, 168 ms | 155, 148 ms | 82, 85 ms |
| M2M model: PMCD to verdict | | 162, 153 ms | 164, 155 ms | 91, 88 ms |
| benchmark model: parse the text | 1,584 ms | | | |
| benchmark model: compile | 182 ms | | | |
| benchmark model: PMCD to verdict | | 299 ms | 131 ms | 131 ms |

- legend-engine: `bazel-bin/tools/engine-runner/compile_all_bench engine --model <file> --runs 15` (20 for the
  benchmark model), the median of the runs after the seventh. Its compile starts from protocol objects in memory;
  lite's routes include reading the text or the PMCD.
- lite: the pure/v1 compile route in one process a variant, 40 runs, two passes (both shown).
- Typing the 900 M2M sets is about 70 ms of lite's 158 ms. It is unchanged by the amendment: M2M stays typed.

```python
# SCRATCH (never committed): an M2M benchmark model. K mappings, each E target classes mapped from E source classes
# by Pure (model-to-model) sets with 13 property mappings of mixed shapes; every third set has a ~filter.
import sys
K, E, out = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
w = ['###Pure']
for k in range(K):
    p = 'm%d' % k
    for i in range(E):
        n1, n2 = (i + 1) % E, (i + 2) % E
        w.append('Class %s::S%d { id: Integer[1]; first: String[1]; last: String[1]; nick: String[0..1]; age: Integer[1]; '
                 'score: Float[1]; active: Boolean[1]; born: StrictDate[1]; tags: String[*]; next: %s::S%d[0..1]; items: %s::S%d[*]; }'
                 % (p, i, p, n1, p, n2))
        w.append('Class %s::T%d { id: Integer[1]; fullName: String[1]; nick: String[0..1]; ageNext: Integer[1]; adult: Boolean[1]; '
                 'grade: String[1]; scoreText: String[1]; born: StrictDate[1]; tagCount: Integer[1]; tags: String[*]; '
                 'next: %s::T%d[0..1]; items: %s::T%d[*]; itemAges: Integer[*]; }' % (p, i, p, n1, p, n2))
for k in range(K):
    p = 'm%d' % k
    w.append('')
    w.append('###Mapping')
    w.append('Mapping %s::M' % p)
    w.append('(')
    for i in range(E):
        w.append('  *%s::T%d: Pure' % (p, i))
        w.append('  {')
        w.append('    ~src %s::S%d' % (p, i))
        if i % 3 == 0:
            w.append('    ~filter $src.age >= 0')
        w.append("    id: $src.id,")
        w.append("    fullName: $src.first + ' ' + $src.last,")
        w.append("    nick: $src.nick,")
        w.append("    ageNext: $src.age + 1,")
        w.append("    adult: $src.age >= 18,")
        w.append("    grade: if($src.score > 50.0, |'high', |'low'),")
        w.append("    scoreText: $src.score->toString(),")
        w.append("    born: $src.born,")
        w.append("    tagCount: $src.tags->size(),")
        w.append("    tags: $src.tags->map(t|$t->toUpper()),")
        w.append("    next: $src.next,")
        w.append("    items: $src.items,")
        w.append("    itemAges: $src.items->map(x|$x.age)")
        w.append('  }')
    w.append(')')
open(out, 'w').write('\n'.join(w) + '\n')
print(out, K * E, 'sets,', K * E * 13, 'property mappings,', sum(len(l) + 1 for l in w), 'chars')
```

## 5. The rest of legend-pure's structure rules: 27 more mistakes

Written after the decision, from legend-pure's validator read rule by rule, to find every error typing a relational
set's function found that legend-pure also finds (those must stay compile errors once the compile route types no
relational set) and every place lite was already looser. The same clean model, the same three compilers, lite on
`main` at `8bc16670`; the files are beside the first set's.

*2026-12-19, after this table was read:* `r5_enum_mapping_mixed_sources`, `s4_no_root_two_sets` and
`s8_duplicate_enum_mapping_id` are refused by lite now, when the model is built, in legend-engine's words (the first
fidelity pull request; `probes/engine-compile-tests/RESULTS.md`). The table below is as it was read.

| probe | the mistake | legend-pure | legend-engine | lite, `main` |
|---|---|---|---|---|
| `r1_class_to_join_column` | a class-typed property mapped to a join and a column | refused: Mapping error: The property 'firm' doesn't return a data type. However it's mapped to a column or a function. | compiles | refused: property 'firm' of 'w::Person': expected w::Firm, got String |
| `r2_chain_wrong_target` | a join chain landing on a table other than the target set's | refused: Mapping error: the join [DB]@PersonOther does not connect from the source table [DB]PERSON to the target table… | compiles | compiles |
| `r3_enum_property_no_enum_mapping` | an enumeration property mapped to a column with no enumeration mapping | refused: Missing an EnumerationMapping for the enum property 'kind'. Enum properties require an EnumerationMapping in or… | compiles | refused: property 'kind' of 'w::Person': expected w::Kind, got String |
| `r4_enum_mapping_other_enumeration` | an enumeration mapping of another enumeration than the property's | compiles | compiles | refused: property 'kind' of 'w::Person': expected w::Kind, got w::Other |
| `r5_enum_mapping_mixed_sources` | an enumeration mapping with text and integer source values | refused: Enumeration Mapping 'Kind' has Source Types: 'String', 'Integer'. Only one source Type is allowed for an Enumer… | refused: Only one type of source value (integer, string or an enum) is allowed for enumeration mapping | compiles |
| `r7_target_set_wrong_class` | a property's target set of another class than the property's | refused: Mapping Error! The setImplementationId 'w_Person' is implementing the class 'Person' which is not a subType of… | compiles | compiles |
| `r8_second_hop_not_connected` | a second hop that does not touch the table the first lands on | refused: Mapping error: the join [DB]@Other does not contain the source table [DB]FIRM | refused: Mapping error: the join Other does not contain the source table FIRM | compiles |
| `r9_terminal_column_other_table` | a join's terminal column on a table the chain does not end at | compiles | compiles | compiles |
| `r10_column_of_other_table` | a column of a table that is not the set's, with no join | compiles | compiles | refused: relation has no column 'LEGAL' |
| `a1_association_clean` | the clean model with an association mapping (a control) | compiles | compiles | compiles |
| `a2_association_not_connected` | an association mapped through a join that does not touch its source set's table | refused: Mapping error: the join [DB]@Other does not contain the source table [DB]PERSON | compiles | compiles |
| `a3_association_unknown_set` | an association mapping naming a set the mapping does not have | refused: Unable to find source class mapping (id:nope) for property 'firm' in Association mapping 'PersonFirm'. Make sur… | compiles | compiles |
| `a4_association_unknown_property` | an association mapping of a property the association does not have | refused: The property 'nome' is unknown in the Element 'w::PersonFirm' | refused: Can't find property 'nome' in association 'w::PersonFirm' | compiles |
| `a5_association_and_class_both` | a property mapped in its association mapping and in its class mapping | refused: Property 'firm' is mapped twice, once in Association mapping 'PersonFirm' and once in Class mapping 'Firm'. Onl… | compiles | compiles |
| `a6_association_to_column` | an association property mapped to a column | refused: Mapping Error: expected a join | compiles | compiles |
| `a7_association_wrong_target_table` | an association mapped through a join landing on a table other than its target set's | refused: Mapping error: the join [DB]@PersonOther does not connect from the source table [DB]PERSON to the target table… | compiles | compiles |
| `s4_no_root_two_sets` | two sets for one class and no root | refused: The class 'Firm' is mapped by 2 set implementations and has 0 roots. There should be exactly one root set imple… | refused: Class 'w::Firm' is mapped by 2 set implementations and has 0 roots. There should be exactly one root set implem… | compiles |
| `s5_extends_unknown` | a set extending a set the mapping does not have | refused: Invalid superMapping for mapping [f1] | refused: Can't find extends class mapping 'nope' in mapping 'w::M' | refused: Class mapping for 'w::Firm' extends [nope] but no class mapping with set id 'nope' exists in mapping=w::M |
| `s6_main_table_with_extends` | a set that extends another and writes a main table | refused: Cannot specify main table explicitly for extended mapping [f1] | compiles | compiles |
| `s7_embedded_on_primitive` | an embedded mapping on a primitive property | refused: class org.finos.legend.pure.m3.coreinstance.meta.pure.metamodel.type.PrimitiveTypeInstance cannot be cast to cl… | refused: only complex classes can be the target of an embedded property mapping | refused: class 'meta::pure::metamodel::type::String' has no property 'legal' |
| `s8_duplicate_enum_mapping_id` | two enumeration mappings with one id | refused: Invalid ID index for property 'enumerationMappings' on M(14936950) instanceOf Mapping (probe25.pure:22c1-41c1):… | refused: Duplicated enumeration mappings found with ID 'KM' in mapping 'w::M' | compiles |
| `s9_m2m_property_twice` | M2M: one property mapped twice in a set | compiles | compiles | compiles |
| `f1_filter_function_alone` | a store filter that is one function call | compiles | compiles | compiles |
| `f2_filter_literal` | a store filter that is a literal | refused: expected: one of {'is null', 'is not null', '<>', '=', '!=', '<', '<=', '>', '>='} found: ')' | refused: Error in 'w::DB': class org.finos.legend.pure.generated.Root_meta_relational_metamodel_Literal_Impl cannot be c… | refused: expected Boolean, got Integer |
| `f3_join_bare_column` | a join whose condition is a bare column | refused: expected: one of {'is null', 'is not null', '<>', '=', '!=', '<', '<=', '>', '>='} found: ')' | refused: Error in 'w::DB': class org.finos.legend.pure.generated.Root_meta_relational_metamodel_TableAliasColumn_Impl ca… | refused: The system can only find one table in the join. Please use the '{target}' notation in order to define a directe… |
| `f4_join_function_alone` | a join whose condition is one function call over two tables | compiles | compiles | compiles |
| `f5_join_self_no_target` | a join of one table with no {target} | refused: The system can only find one table in the join. Please use the '{target}' notation in order to define a directe… | refused: The system can only find one table in the join. Please use the '{target}' notation in order to define a directe… | refused: The system can only find one table in the join. Please use the '{target}' notation in order to define a directe… |

## 6. What the build does with the 59

`MappingCheckedAsPureTest` holds each as a test: the model, the compile route's verdict, legend-pure's.

- **Refused at compile, as before, now by the mapping's or the store's shape and not by typing** (legend-pure refuses
  each): `t4`, `t5`, `r1`, `r3` (a property mapping whose shape cannot hold its property), `s7` (an embedded mapping
  on a primitive property), `t10`, `f2` (a filter that is not a condition; one no set reads is refused now too).
- **Refused at compile, new** (legend-pure refuses each; lite compiled it): `t11`, `r8` (a join that does not join the
  table its chain has reached), `s2` (a property mapped twice). Section 7 has the rest of both rules, and a bare
  Boolean column as a filter.
- **Compiles now, and is refused when a query first reads the property or the set** (legend-pure and legend-engine
  compile each; lite's typing refused it at compile): `t1`, `t3`, `t6`, `r4`, `r10` on the property, in the typer's
  words; `t7` on the property, `t9` and `t10b` on the set, as not supported.
- **Unchanged:** the names, M2M, and the rest.
- **Still looser than legend-pure, as on `main`** (twelve here and two more in section 8, for fidelity, the plan's
  step 3; legend-engine refuses
  `r5`, `a4`, `s4` and `s8` too): `r2` and `a7` (a join chain landing on a table other than the target set's), `r5`
  (an enumeration mapping's mixed source types), `r7` (a target set of another class), `a2` (an association's join not
  touching its source set's table), `a3` (an association mapping naming a set the mapping lacks), `a4` (an association
  mapping of a property the association lacks), `a5` (a property mapped in its association mapping and its class
  mapping), `a6` (an association property mapped to a column), `s4` (two sets and no root), `s6` (a main table written
  on a set that extends another), `s8` (two enumeration mappings with one id). *2026-12-19: `r5`, `s4` and `s8` are
  closed (PR #372: the model's errors, on every edition), and `a4` by the PR stacked on it; ten remain of the
  fourteen.*

## 7. After the first audit of PR #336: 23 more shapes

The audit (xhigh, on `89fe66d9`) failed the first build: its new rules refused mappings legend-pure compiles, and
the compile route had stopped typing a clean-sheet mapping's code. Each rule it questioned was probed through the
three compilers before it was changed; the files are beside the others. "lite, first build" is `89fe66d9`.

| probe | the shape | legend-pure | legend-engine | lite, `main` | lite, first build | lite, this build |
|---|---|---|---|---|---|---|
| `d1_embedded_then_join` | a property embedded, then joined | compiles | compiles | compiles | refused | compiles |
| `d2_join_then_embedded` | a property joined, then embedded | compiles | compiles | compiles | refused | compiles |
| `d3_unrouted_then_routed` | a property joined to no named set, then to a named one | compiles | compiles | compiles | refused | compiles |
| `d4_routed_twice_one_set` | a property joined twice to one named set | refused: Duplicate mappings found for the property 'firm' (targetId: f2) in the mapping for class Person… | compiles | compiles | refused | refused: Duplicate mappings found for the property 'firm' in the mapping for class w::Pe… |
| `d5_unrouted_then_default_id` | a property joined to no named set, then to its class's default set by name | refused: Duplicate mappings found for the property 'firm' (targetId: w_Firm) in the mapping for class Pe… | compiles | compiles | refused | refused: Duplicate mappings found for the property 'firm' in the mapping for class w::Pe… |
| `d6_routed_then_unrouted` | a property joined to a named set, then to no named one | compiles | compiles | compiles | compiles | compiles |
| `d7_embedded_twice` | a property embedded twice | refused: Duplicate mappings found for the property 'firm' (targetId: w_Person_firm) in the mapping for c… | compiles | compiles | refused | refused: Duplicate mappings found for the property 'firm' in the mapping for class w::Pe… |
| `d8_extends_routes_parents_property` | a set that extends another and routes a property its parent joins | compiles | compiles | compiles | refused | compiles |
| `d9_extends_own_line_twice` | a set that extends another and maps one of its own properties twice | refused: Duplicate mappings found for the property 'age' (targetId: ?) in the mapping for class Person,… | compiles | compiles | compiles | refused: Duplicate mappings found for the property 'age' in the mapping for class w::Per… |
| `d10_extends_remaps_parents_property` | a set that extends another and maps a property its parent maps | compiles | compiles | compiles | compiles | compiles |
| `j1_filter_chain_not_from_table` | a class mapping's filter through a join that does not touch the set's table | refused: Mapping error: the join [DB]@Other does not contain the source table [DB]PERSON | compiles | compiles | refused | refused: Mapping error: the join 'Other' does not join the table 'PERSON', which its cha… |
| `j2_function_nav_not_from_table` | a join inside a function that does not touch the set's table | refused: Mapping error: the join [DB]@Other does not contain the source table [DB]PERSON | refused: Mapping error: the join Other does not contain the source table PERSON | compiles | refused | refused: Mapping error: the join 'Other' does not join the table 'PERSON', which its cha… |
| `j3_filter_chain_connected` | a class mapping's filter through a join from the set's table (a control) | compiles | compiles | compiles | compiles | compiles |
| `j4_function_nav_connected` | a join inside a function from the set's table (a control) | compiles | compiles | compiles | compiles | compiles |
| `j5_function_nav_second_hop_not_connected` | a chain inside a function whose second hop does not touch the table the first lands on | refused: Mapping error: the join [DB]@Other does not contain the source table [DB]FIRM | refused: Mapping error: the join Other does not contain the source table FIRM | compiles | refused | refused: Mapping error: the join 'Other' does not join the table 'FIRM', which its chain… |
| `g1_groupby_nav_not_from_table` | a ~groupBy key through a join that does not touch the set's table | compiles | compiles | compiles | refused | compiles |
| `g2_groupby_nav_connected` | a ~groupBy key through a join from the set's table (a control) | compiles | compiles | compiles | compiles | compiles |
| `b1_filter_boolean_column` | a store filter that is a bare Boolean column | refused: expected: one of {'is null', 'is not null', '<>', '=', '!=', '<', '<=', '>', '>='} found: ')' | refused: Error in 'w::DB': class org.finos.legend.pure.generated.Root_meta_relational_me… | compiles | refused | refused: The filter 'Adults' of the database 'w::DB' is not a condition: a filter compar… |
| `b2_join_boolean_column` | a join whose condition is a bare Boolean column | refused: expected: one of {'is null', 'is not null', '<>', '=', '!=', '<', '<=', '>', '>='} found: ')' | refused: Error in 'w::DB': class org.finos.legend.pure.generated.Root_meta_relational_me… | refused | refused | refused: The system can only find one table in the join. Please use the '{target}' notat… |
| `c4_binding_column` | a property of a class read from a column through a Binding | no such grammar | compiles | refused | refused | compiles |
| `c5_binding_join_column` | a property of a class read from a column after a join through a Binding | no such grammar | compiles | refused | refused | compiles |
| `c6_binding_on_primitive` | a primitive property read through a Binding | no such grammar | refused: Binding transformer can be used with complex properties only. Property 'name' r… | compiles | compiles | compiles |
| `c7_binding_class_not_in_binding` | a property of a class read through a Binding that does not include the class | no such grammar | refused: Class: w::Profile should be included in modelUnit for binding: w::PB | refused | refused | compiles |

What the probes settled:

- **A property mapped twice (`d`).** legend-pure counts a property's lines in one set or embedded mapping, each
  routed to a set: the one written, else its class's default, and an embedded mapping to its own. A second line is
  refused when the line before it routes to no set (a data type's) or to the same one. The first build compared only
  written routes, over a set already holding its parent's lines, so it refused `d1`, `d2`, `d3` and `d8` (and
  legend-engine's own `milestoningMapWithEmbeddedDuplicateProperty` and `testSubtypeMapping`: twelve new load walls in
  the manifest-world census) and compiled `d9`. This build answers all ten as legend-pure does.
- **A join that does not start at the table its chain has reached (`j`, `g`).** legend-pure refuses it in a property
  mapping, inside a function and in a class mapping's `~filter`, and compiles it in a `~groupBy` key. The first build
  refused `g1`; this one compiles it. legend-engine compiles the `~filter` (`j1`): the one place lite, following
  legend-pure, differs from it (register relational-filter-join-not-from-table, posted, not yet ruled then:
  section 11).
- **A bare Boolean column as a filter (`b1`).** Both upstreams refuse it; `main` typed it and compiled it, its type
  being Boolean. This build refuses it with every other filter that is not a condition. An answer that moves, not
  in the list the user approved: posted.
- **A value read through a Binding (`c`).** legend-engine's alone. lite's model dropped the Binding, so the first
  build's rule that a class is mapped by a join refused legend-engine's own shape, and with it the whole stress
  model (six CI targets). The property mapping now carries its Binding and has no such rule. lite reads through no
  Binding: `main` refused the property when the model was compiled, by typing; this build refuses it where a query
  reads it, in the same words. legend-engine also checks the Binding against its property at compile, and lite does
  not. For a primitive property (`c6`) that is as on `main`: lite compiles it and reads the column as it is. For a
  class its Binding does not include (`c7`) it is new: `main` refused the mapping, as legend-engine does, though by
  typing and not by the Binding's rule; this build compiles it and refuses the property at use. An answer that
  moves away from legend-engine's at compile: posted. A Binding's own rules are fidelity (step 3).
- **A clean-sheet mapping's code** has no record and no expansion: its functions are the user's Pure, in the model.
  The first build left every mapping's functions out of the compile route and so typed these nowhere (seven broken
  clean-sheet mappings compiled). This build leaves out only the functions an expansion writes
  (`ExpansionOnDemandTest.theCompileCheckTypesACleanSheetMappingsCode`).

## 8. After the second audit of PR #336: five more

The re-audit (xhigh, on `bc2fe51d`) read three more shapes of the two rules out of legend-pure's source and marked
each "unproven by run". Run, 2026-12-18:

| probe | the shape | legend-pure | legend-engine | lite, `main` | lite, this build |
|---|---|---|---|---|---|
| `k1_routed_join_not_from_table` | a property routed to a named set through a join that does not touch the set's table | refused: Mapping error: the join [DB]@Other does not contain the source table [DB]PERSON | refused: Mapping error: the join Other does not contain the source table PERSON | compiles | compiles |
| `k2_routed_join_connected` | a property routed to a named set through a join from the set's table (a control) | compiles | compiles | compiles | compiles |
| `d11_embedded_with_id_then_join_same_id` | a property embedded under a written id, then joined to that id | refused: Duplicate mappings found for the property 'firm' (targetId: f2) in the mapping for class Person… | refused: Error in 'w::M': … EmbeddedRelationalInstanceSetImplementation_Impl cannot be cast to … | compiles | compiles |
| `d12_local_property_twice` | a local property mapped twice | compiles | compiles | compiles | compiles |
| `d13_local_property_once` | a local property mapped once (a control) | compiles | compiles | compiles | compiles |

- `k1` and `d11` are two more places lite is looser than legend-pure, on `main` as after this: named in
  `MappingCheckedAsPureTest` with the twelve, for fidelity (step 3). No answer moves.
- `d12`: legend-pure compiles a local property mapped twice, and so does lite. The audit read it as refused.

## 9. After the third audit of PR #336: the join fix out again, and a union

The third audit (xhigh, on `3e356afb`) failed on the join fix, in the PR for that one commit on the user's word
("Yes do audit", asked "Shall I run the third audit on PR #336 with the join fix included?"):

- **A union read a refused join as no join.** The fix left a join whose condition the typer refused off the row its
  set's function builds. Where the class is mapped by a union and one member's join is refused, the union's build
  read the missing join as a member that does not map the property, and answered: `$p.firm.legal` planned
  `CAST(NULL ...)` for that member's rows, `$p.firm->isEmpty()` counted them, a graph fetch wrote `firm` as null. A
  missing value where a refusal belonged. Before the fix every query on the class was refused; on `main` the model
  does not compile.
- **It also tripped a guard:** three `catch` blocks that return a value (`SystemErrorShapeGuardrailTest`, 30 to 33
  against a pin of 32), which CI caught on that commit.
- **Reverted** (`3bfe00c2`): the PR's code is `5c6f2c5e`'s again, byte for byte (`git diff 5c6f2c5e HEAD --
  core/src/main` is empty), so section 3's timings of `5c6f2c5e`, on the JVM, in Node and in Chromium, are the
  head's. The fix is step 4's, with the refusal kept on the pipeline for every reader to raise.
- **A union today** (`MappingCheckedAsPureTest.aUnionMembersRefusalRefusesEveryQueryOnTheClass`): a member's refused
  property, or its refused join, refuses every query on the class, the ones that read none of it included. That is
  louder than the design's "a query not reading that property answers", which holds for a set queried on its own:
  posted to the user.

## 10. The refusal invariant: one thing broken, every query

Three audits each found a query shape nobody had tried (a Binding, a union, a routed join). So the shapes are a grid
now, not a list of what came to mind: `RefusalInvariantTest` (2026-12-18).

- **The rule.** Of one clean model and the same model with one thing broken: a query that reads the broken thing is
  refused, in the typer's words; any other plans exactly the clean model's SQL, or is refused in those words. SQL
  that differs is an answer computed without the broken thing, and fails. Each cell is planned alone on a model just
  built, and among all the queries on one model in both orders: the three agree.
- **The grid**, about 6,000 cells:
  - twelve kinds of class mapping: plain; read through an include; `~distinct`; a union, the break in either member;
    extends, the break in the parent or in the child; embedded; embedded otherwise a join; an association mapping;
    a property routed to a second set, the break in the root set or in the set routed to;
  - twelve breaks: a formula of the wrong type, an unknown function, a column of another table, a text column for a
    date, another enumeration's mapping, one column for one-or-more (on the person's lines, the firm's, an embedded
    line), and an unknown function in a join and in a filter;
  - 49 queries: a projection (and the old `project`), a derived property, a filter, a sort, a group, a navigation,
    an `exists`, the association read backwards, a graph, the values themselves, a count, and a class mapped model
    to model from the person's.
- **It finds the third audit's fault.** With the join fix of `3e356afb` applied to the head, 28 cells fail, each
  "answered though it reads the broken thing", all in the two union shapes with the join broken. With it out, none.
- **On the head: no wrong answer, and the order of queries changes nothing.**
- **Where the refusal is louder than a property's own** (`LOUDER_THAN_NEEDED`, each by name: a query that reads none
  of the broken thing is refused all the same, in the break's words):
  1. a join a class mapping's line names, its condition refused: every query on the set (section 9; posted);
  2. a union: a member's break refuses every query on the class (section 9; posted);
  3. an association mapping: one direction's refused join refuses the other direction's queries too, its mapping
     being one function of both. Found here;
  4. a property routed to a second set (`firm[f2]`): a break in that set refuses every query through the
     navigation, whatever it reads of the firm (the root set's break is its property's). Found here;
  5. a `~distinct` set: a column of another table is refused where any query reads the set, in the words of the
     set's own list of columns (`unknown column 'LEGAL'`, naming the set's function). Found here.
- **A `~distinct` set's SQL moves with a break,** as the mapping writes it: `born: PERSON.BORN_TEXT` puts
  `BORN_TEXT` in the set's `SELECT DISTINCT` for every query, the mapping's own list of columns. The grid compares
  such a set's SQL but for that list.
- **Found on the way, on `main` too (`8bc16670`), and no part of this change:** where a firm is embedded *otherwise
  a join*, `$p.firm.legal` in a projection reads the embedded line's column (`PERSON.FIRM_NAME`) and in a graph
  reads the firm's own set through the join (`FIRM.LEGAL`): two columns for one property. Which is legend-engine's
  has not been run.

## 11. The compile check by edition

The user, 2026-12-18: "Agreed on all, including lite query time refusal in engine mode", asked "Do you want this as
the decision: engine mode checks what legend-engine checks, pure mode what legend-pure checks, and lite mode adds
full type checking, with first-query refusal kept in every mode?" (their proposal, that day: "I wonder if in engine
mode we should follow engine structure only, but it lite mode do the real type checking"). Before building it they
asked: "Do you think it's implementable? Do we need to do and spikes to actually prove to ourselves instead of
guessing?" So it was spiked, then built, and both were run against the two upstream compilers and against
legend-engine's answers to queries.

### What it was decided on

- **The two upstream compilers disagree.** Of the 87 broken mappings of sections 1, 5, 7 and 8, legend-engine
  4.145.0 compiles 19 that legend-pure 5.99.0 refuses (`t4`, `t5`, `m5`, `s2`, `r1`, `r2`, `r3`, `r7`, `a2`, `a3`,
  `a5`, `a6`, `a7`, `s6`, `d4`, `d5`, `d7`, `d9`, `j1`), and refuses 36 of the 87: 11 names nothing declares, 12
  structure rules, 5 mistakes in an M2M mapping, 2 of a Binding's, and 6 by a `ClassCastException` of its own.
  Neither types a relational mapping: the 14 mistakes of type compile on both.
- **What legend-engine does with a query on each** was not known. So each model was given a runtime and rows, and
  sixteen queries were asked of legend-engine itself: `probes/engine-queries/RESULTS.md`.

### The spike (a prototype over PR #336's head, not committed)

The compile route given a mode by a switch. Its compile verdicts met the two compilers but for the gaps already
named, with one loss: moving every shape rule out of the model's build let "an embedded mapping on a primitive"
compile in legend-engine's mode, which legend-engine refuses. That rule is both upstreams', and stays in the build.
Eight of lite's own tests moved, each checking in lite's edition what became an upstream edition's behaviour. Its
timings said the engine mode would keep section 3's speed and the lite mode would cost `main`'s time; the build's
are below.

### The build

- **`EditionRules.mappingChecks`** says what an edition's compile check holds of a relational mapping: names
  (`engine`), legend-pure's five structure rules besides (`pure`), the five and the typing of every relational set
  (`lite`). The type-checker asks it and runs the check (`SpecCompiler.checkEveryBody`); the planner asks the
  type-checker for the failures.
- **The five left the model's build** for the mapping's record, which answers them where it is asked
  (`MappingExpansion.structure`) and takes nothing of an edition. The build holds what every edition refuses, so a
  model builds alike in the three. (As first built, each edition's list of checks was handed to the planner and
  the normalizer, which branched on it in some fifteen places: a flag outside the edition's one reader, the fourth
  audit's first finding. The check moved into the type-checker; the timings below are of the build before the
  move, and section 12 has the build after it.)
- **Compile verdicts, the 87 probes, each edition against its upstream** (`MappingCheckedByEditionTest`,
  `MappingCheckedAsPureTest`): legend-pure's edition differs from legend-pure in the fourteen probes section 6 to 8
  name, and nothing else; legend-engine's edition differs from legend-engine in nine: looser in six structure rules
  (`r5`, `a4`, `s4`, `s8`, `k1`, `d11`) and a Binding's two (`c6`, `c7`), stricter in one (`m5`, an M2M set's filter
  that is not Boolean: the user's Pure, typed in every edition, which legend-pure refuses too). lite's edition
  refuses everything `main` refuses and eleven probes more, each a rule an upstream holds (`s2`, `d4`, `d5`, `d7`,
  `d9`: a property mapped twice; `j1`, `j2`, `j5`, `r8`, `t11`: a join chain that leaves the table it reached; `b1`:
  a store filter that is not a condition); one failure a mistake.
- **Queries, legend-engine's edition against legend-engine's own answers:** 1,440 cells (90 models, 16 queries);
  513 the same rows, 638 failing on both, 2 with other rows (`d1`, on `main` too). The rest, each cell accounted
  for, in `probes/engine-queries/RESULTS.md` (its counts are of the build section 12 ends on: five cells moved).
- **Two wrong answers the comparison found, both on `main` too** (as this section's build refused them; the fourth
  audit found the first refused in one placement of its two lines alone, and section 12 ends with the second
  refused, by a count of lite's own, and the first answered as on `main` again, for a change of its own)**:**
  1. *A property routed to one set by two lines* (`d4`). `main` plans a route for each line and a `UNION ALL` of
     them: each row twice. legend-engine reads one join, either condition matching (`d14`, `d15`: `on (root.FIRM_ID
     = firm_0.ID or root.AGE = firm_0.ID)`), which lite's expansion does not write. The property is left out of the
     set's function with its reason, and a query that reads it is refused. Three ways of refusing it were tried: an
     error thrown by the expansion (the expansion raises no model error: step 1's guard); a gap raised where the
     routes are collected (the model's build collects them too, so every edition refused the model at compile); and
     the one kept, where the routes are classified, which already leaves a property out with a reason.
  2. *A data type's property mapped by two lines* (`s2`). PR #336's earlier builds refused it when the model was
     built. With the rule the compile check's, legend-engine's edition compiled it again, and the last line
     answered, as on `main`. legend-engine refuses a query that reads such a property and answers one that does
     not. So the set's constructor gives the property both lines' values, each one value: the typer refuses a
     property that takes one, on that property, wherever a query reads it (a graph fetch too, which leaving the
     property out would have answered null). A property of many values would hold both, which neither upstream
     reads: its set is refused as not supported. A set that extends another keeps its parent's two lines, and its
     own, through the merge (the grid found the parent's read through a child answering).
- **The refusal grid** (section 10) with three breaks more, two lines for one property (on the set, on the set
  navigated to, in an embedded mapping), fifteen breaks in all: no wrong answer; three cells join its two louder
  families (a union reads a member's every line; a set a property is routed to is read whole).
- **Speed, measured** (the benchmark model; `main` at `882b7d5a` against the branch with it merged; the JVM's warm
  medians of three passes; Node 22 and Chromium, the two modules paired in one process):

  | | `main` | this build | |
  |---|---|---|---|
  | legend-engine's compile, from PMCD: Chromium | 766 ms | 311 ms | 2.4 times faster (every pair of 20) |
  | from text: Chromium | 821 ms | 350 ms | 2.4 times faster |
  | from PMCD: Node | 1,000 ms | 422 ms | 2.4 times faster |
  | from text: Node | 1,125 ms | 480 ms | 2.4 times faster |
  | from PMCD: the JVM | 248 ms | 121 ms | 2.0 times faster |
  | from text: the JVM | 309 ms | 165 ms | 1.9 times faster |
  | lite's own check (`model/check`): Chromium | 802 ms | 812 ms | the same: pairs' ratio 1.00, 16 of 30 faster |
  | Node | 1,108 ms | 1,133 ms | the same: 0.98, 13 of 30 |
  | the JVM | 283 ms | 297 ms | medians 5% apart, the fastest runs the same (248 and 252 ms), a 250-run profile the same (327.5 and 328.5 ms) |
  | lambdaReturnType: Chromium, Node, the JVM | 281, 274, 93 ms | 291, 298, 93 ms | 2 to 3% slower in the browser's module (pairs 0.98 and 0.97) |
  | lambdaRelationType: Chromium, Node, the JVM | 225, 323, 91 ms | 220, 324, 88 ms | the same (pairs 1.01 and 1.01) |
  | jsonToGrammar, which this does not touch: Chromium, Node | 171, 244 ms | 171, 240 ms | the same (1.01 and 1.00): the run's noise |
  | the compile check from text, by edition, the JVM | 285 (engine), 288 (pure), 278 ms (lite) | 142, 143, 302 ms | the upstream editions 2.0 times faster; lite's as its own check above |

  A pairs' ratio is good to about 4%: jsonToGrammar, which no build here touches, read 0.96 to 1.04 over seven
  runs. What the timing found and removed: the spec compiler walked every typed function for the typer's
  per-property refusals, on every route, and lite's check walked each again (3 to 6% of lite's check in the
  browser's module; the typer now counts the refusals it writes, and a body is walked only where one was written);
  and lite's check wrote the functions of the user's Pure that the full expansion writes again. What remains of
  lite's own cost is the five rules' second pass over each mapping's lines, 1.8% of the check on the JVM's profile,
  nearly all of it one look-up: a property's type, found by reading down its class's properties
  (`KnowledgeLayer.propertyType`, 2.7% of `main`'s check and 3.8% of this one's). An index of a class's properties,
  or binding once (step 4), takes it out for every route.

  legend-engine's routes answer the benchmark model byte for byte as `main` answers it (the five routes, compared).
- **The ledgers.** `OneSeamLedgerTest` and `OneSeamScoreboardTest` do not move: the lists are the core's
  (`EditionRules`), no hook supplies them. A first build that had the edge's `EditionRows` supply each list cost
  two call sites (`EditionRows` 26 to 28) and two scoreboard pins, and was dropped. `EditionReadsLedgerTest` counts
  one new read, the spec compiler asking `EditionRules.mappingChecks`: posted to the user 2026-12-18 (the go-ahead
  had been asked on one pin of `OneSeamLedgerTest`, 26 to 27, which this build does not move), and **added on the
  user's word, 2026-12-19** ("Yes"; the design's last amendment has the question). Until then the row was not in
  the ledger, and `EditionReadsLedgerTest` and `SystemEditionReadsLedgerTest` failed on it: CI's two guard lanes,
  and `gates green`.

### Found on the way, on `main` too, and no part of this change

Each run against legend-engine 4.145.0 on H2 (`probes/engine-queries/RESULTS.md`):
- `d1`, a property embedded and then joined (both upstreams compile it): legend-engine reads the embedded column,
  lite the join. Other rows.
- `r2`, a join chain whose mapping names another table than the class is mapped on: lite joins the class's table
  and answers; legend-engine's SQL fails in the database.
- A graph fetch of a property no line maps: lite answers null; legend-engine fails (43 cells).
- `t2b`, a text column for an Integer property: lite's SQL reads an Integer and the database refuses a text that
  is no number, when the query runs; legend-engine answers the text.
- An embedded mapping *otherwise* a join: a projection reads the embedded column and a graph fetch the join
  (section 10).

## 12. After the fourth audit of PR #336: the check in the type-checker, and a property mapped twice

The fourth audit (Opus, 2026-12-18) failed the build of section 11 on two things.

### The edition's say had left the type-checker

Section 11's build handed each edition's list of checks to the planner and to the normalizer, and both branched on
it: by the one-seam ruling a flag, allowed nowhere but in the edition rows' one reader. The user, of the heavier
fix first drawn: "Why can't typer read the rules from the same place that already reads the rules?" It can:
- the type-checker runs the compile check (`SpecCompiler.checkEveryBody`) and asks `EditionRules.mappingChecks`
  itself; the planner asks it for the failures;
- the mapping's record answers two questions that take nothing of an edition: `MappingExpansion.check` (its
  functions in the user's Pure) and `MappingExpansion.structure` (legend-pure's five rules);
- `model.MappingCheck` is deleted.

Three should-fix findings went with it: lite's check now skips the functions of the refused class mapping alone,
so a mapping's other class mappings' type errors are told beside its structure refusal; the five rules reach the
set of an AggregationAware view again; and a test runs each edition's check and asserts which expand a mapping.

### A property mapped twice was refused in one placement of its two lines

Section 11 refused `firm[f2]: @A, firm[f2]: @B` where `f2` is neither the root set nor a union's member, and
answered every other placement as `main` does. So every placement was written as a model, 24 of them and four more
after the sixth audit, and asked of legend-engine 4.145.0, of lite on `main` and of legend-pure's rule:
`probes/mapped-twice/RESULTS.md`, each of legend-engine's answers kept (`engine-answers.tsv`).

- **legend-pure** refuses the mapping where the second line follows the first for its set. Two lines to one set
  with a line to another set between them it compiles (`firm[f1]: @A, firm[f2]: @A, firm[f1]: @A`; run on its own
  compiler, 2026-12-19): it keeps one line a property and compares each new line with that one alone.
- **legend-engine** compiles it, refuses a query that reads a data type's property with two lines, and reads a
  class's by where the lines stand: the last line's join alone (no set named, or the root's id); either join's
  rows (a set that is not the root); no firm for the rows of one member (a union's member, two joins); the firm
  once (a union's member, one join twice); an error (a class mapped by a union, no set named); and inside an
  embedded mapping both joins' rows in a projection and the last join's alone in a graph of the same mapping.
- **lite on `main`** reads the first line's join where legend-engine reads the last's (other rows), both lines'
  rows where the lines name a set that is not the root (a union's member: each row twice for a line written
  twice), and the last line's value of a data type's property (a wrong answer).

### A refusal for a class's property, built three ways, and why none stands

The rule first built (posted to the user 2026-12-18, never ruled): a property its set maps twice, by legend-pure's
count, is never answered, in any edition. For a data type's property that is one refused binding, which every
reader of the property meets. For a class's property it was built three times.

1. **On the binding, as a data type's is.** The refusal grid found two readers that do not look at a binding: a
   filter asking whether the firm exists answered, and so did a union. A navigation is read through its join's
   slot and its routes besides its binding.
2. **By leaving the property out of the set's synthesis,** as a route to an unknown set is left out, a union's
   class refused where a member did so. The fifth audit (Opus, 2026-12-19) found what that still answered: a
   union's member reached through the person's routes to the members (`firm[f1]: @J, firm[f2]: @J`, with `f1`
   mapping its address twice). A union reads a member with no navigation as one that does not map the property,
   so `$p.firm.addr.city` answered `Oslo, Lima, NULL, NULL` where the clean model answers `Oslo, Lima, Oslo, Lima`.
   A third carrier was tried on the way and is not one: a set's function withheld by the expansion. A class with a
   second set is then answered from that set (`x1` and `x6` answered the parent's join so), a fault on `main` for
   any set the expansion withholds.
3. **By failing the set's function** (the type-checker raising for the second binding of a class's property): the
   path a join's condition the typer refuses already takes. The sixth audit (Opus, 2026-12-19) confirmed it sound
   for every reader, and failed the build on the count. It counted as legend-pure counts, a line against the line
   of its property just before, so two lines to one set with a line to another set between them were not counted,
   compiled, and answered as `main` answers: `n1` to `n4` of the probes, run on all three. legend-pure compiles
   `n1`, `n2` and `n3`, so its count was never the count of "two lines to one set". And the carrier is loud: every
   query on the set, 51 cells of section 11's comparison where legend-engine answers, 31 of them in the three
   probes where one line is written twice (`d4`, `d5`, `d7`), which legend-engine reads as one.

Stepped back from: the three builds patched one question, where to put a refusal that some reader of a navigation
does not see, and the last found a second, what "twice" means when legend-pure's own count is by adjacency. Both
have a right answer, and neither is a patch on this change: lite's own count (two lines of one property to one
set, wherever they stand), and a refusal on the property that every reader raises (the design's step 4, which
binds once and keeps the refusal on the pipeline). So the class's property rule is taken out of this change, to be
built as its own, with its own evidence and the user's ruling on what it refuses.

### What stands

- **A data type's property with two lines is refused where a query reads it,** naming it, in every edition, and
  any other query answers, as legend-engine refuses it. The expansion binds the property a second time, as the
  mapping has it, and the type-checker refuses a property a set's function binds twice (`NewChecker`). The count
  is lite's own: any two lines of the property in the set, whatever the lines are and wherever they stand, a
  set's own lines replacing those of the set it extends (`MappingReferences.dataTypeMappedAgain`,
  `MappingPrePass.mergeLine`). A property of many values the same (its whole set was refused in an earlier
  build). On `main` the last line's value answered: a wrong answer.
- **A class's property mapped twice is answered as on `main`,** which is neither upstream's answer: the first
  line's join where the lines name no set, or the root set (legend-engine reads the last's); both lines' rows
  where they name a set that is not the root, a union's member among them (a line written twice: each row
  twice); the last line's in a set that extends another. A defect this change leaves standing, pinned by name
  (`MappingCheckedByEditionTest.aClassPropertyMappedTwiceIsStillAnswered`: thirteen placements of the person's
  own lines, the parent's line beside the child's, a property embedded twice;
  `aClassPropertyMappedTwiceBeyondItsOwnSetIsStillAnswered`, after the seventh audit: inside an embedded mapping,
  and in a union's member reached through the person's routes and through an association's own mapping).
- **The compile check,** in lite's and legend-pure's editions, refuses both where legend-pure's count does
  (`MappingReferences.once`), as section 11 built it.

**Measured on the build that stands:**
- The 28 placement models, every query, against the same run on `main`, cell by cell: the class's property
  models answer `main`'s rows in every cell; `x4` and `e3`, a data type's property with two lines, are refused
  where the property is read (nine queries and four) and answer `main`'s rows elsewhere.
- A data type's property with two lines of each kind a set can write (a column, another column, a formula, a
  column through a join, a bare join), in every pair and both orders, side by side and with the set's other lines
  between: refused where read, and the other queries answer (`MappingCheckedByEditionTest`).
- The refusal grid (section 10): 13 kinds of class mapping (the thirteenth a union's member read through the
  person's routes to the members), 16 breaks (four of them two lines for a data type's property: on the set, a
  property of many values, on the set navigated to, in an embedded mapping), 49 queries: no wrong answer, each
  refusal wider than its property pinned by name.
- The 1,440 cells of section 11, against legend-engine's answers: the same rows 515 (513 on section 11's build);
  both fail 636; legend-engine answers and lite refuses 31 (34), none of them a property mapped twice; other rows
  3 (2): `d1`, and `d4`'s projection through the firm, each row twice, as on `main`
  (`probes/engine-queries/RESULTS.md`).

**Speed, measured again** (the user: "If we are making changes we have to compare timings of lite jvm and wasm
again to make sure we don't lose the speed"). The benchmark model; `main` at `882b7d5a`; section 11's way (Node and
Chromium paired in one process, 20 or 30 pairs; the JVM's warm medians of three passes). Three runs. The build that
stands, on a quiet machine:

| | `main` | the build that stands |
|---|---|---|
| legend-engine's compile, from PMCD: Chromium | 815 ms | 330 ms (2.5 times faster; 20 of 20 pairs) |
| from text: Chromium | 848 ms | 381 ms (2.2) |
| from PMCD: Node | 1,097 ms | 442 ms (2.5) |
| from text: Node | 1,145 ms | 507 ms (2.2) |
| from PMCD: the JVM | 256 ms | 127 ms (2.0) |
| from text: the JVM | 313 ms | 176 ms (1.8) |
| lite's own check (`model/check`): Chromium | 857 ms | 866 ms (pairs 1.00, 15 of 30 faster) |
| Node | 1,165 ms | 1,209 ms (0.96, 8 of 30) |
| the JVM | 324 ms | 322 ms |
| lambdaReturnType: Chromium, Node, the JVM | 221, 300, 93 ms | 220, 306, 94 ms (1.00, 1.00) |
| lambdaRelationType: Chromium, Node, the JVM | 229, 311, 90 ms | 220, 307, 94 ms (1.02, 0.99) |
| jsonToGrammar, which this does not touch: Chromium, Node | 173, 245 ms | 171, 247 ms (1.00, 1.00) |
| the compile check from text, by edition, the JVM | 303 (engine), 306 (pure), 304 ms (lite) | 147, 149, 304 ms |

legend-engine's five routes answer the benchmark model byte for byte as `main` answers it. The compile route is
2.2 to 2.5 times `main`'s speed in the browser's module and 1.8 to 2.0 on the JVM; the type routes and
jsonToGrammar are `main`'s. **lite's own check is `main`'s time in Chromium and on the JVM, and up to 4% slower in
Node** (pairs 0.96 here, the build faster in 8 of 30; in the three runs before 0.96, 1.01 on the noisy machine,
and 0.98): it runs legend-pure's five rules besides `main`'s typing, and reports eleven more errors.

The two runs before, of two earlier builds (the first on a quiet machine, the second while the fifth audit's own
builds ran):

| | `main` | the build of the fourth audit's fixes | `main` | the head the fifth audit read (`3793d599`) |
|---|---|---|---|---|
| legend-engine's compile, from PMCD: Chromium | 835 ms | 338 ms (2.5 times faster) | 945 ms | 405 ms (2.3 times) |
| from text: Chromium | 930 ms | 387 ms (2.4) | 1,089 ms | 478 ms (2.3) |
| from PMCD: Node | 1,166 ms | 478 ms (2.5) | 1,301 ms | 532 ms (2.3) |
| from text: Node | 1,196 ms | 518 ms (2.3) | 1,392 ms | 566 ms (2.4) |
| from PMCD: the JVM | 274 ms | 129 ms (2.1) | 295 ms | 161 ms (1.8) |
| from text: the JVM | 320 ms | 180 ms (1.8) | 332 ms | 189 ms (1.8) |
| lite's own check (`model/check`): Chromium | 882 ms | 899 ms (pairs 0.99, 15 of 30 faster) | 1,340 ms | 1,273 ms (1.05, 16 of 30) |
| Node | 1,195 ms | 1,243 ms (0.96, 12 of 30) | 1,489 ms | 1,443 ms (1.01, 15 of 30) |
| the JVM | 342 ms | 348 ms | 332 ms | 338 ms |
| lambdaReturnType: Chromium | 242 ms | 262 ms (0.93, 4 of 20) | 274 ms | 265 ms (1.06, 13 of 20) |
| Node | 323 ms | 316 ms (1.02, 13 of 20) | 370 ms | 382 ms (1.01, 13 of 20) |
| the JVM | 92 ms | 95 ms | 116 ms | 135 ms (fastest runs 76 and 79 ms) |
| lambdaRelationType: Chromium, Node, the JVM | 248, 323, 97 ms | 255, 325, 100 ms (0.97, 0.98) | 273, 370, 139 ms | 291, 404, 129 ms (0.99, 0.91) |
| jsonToGrammar, which this does not touch: Chromium, Node | 205, 250 ms | 199, 246 ms (1.07, 1.02) | 198, 303 ms | 197, 329 ms (0.98, 0.93) |
| the compile check from text, by edition, the JVM | 319 (engine), 350 (pure), 325 ms (lite) | 155, 162, 331 ms | 305, 301, 303 ms | 146, 151, 302 ms |

legend-engine's five routes answer the benchmark model byte for byte as `main` answers it, in these runs too. The
type routes moved inside the runs' noise, which the route no build touches shows (7% one way in the first run, 7%
the other in the second): lambdaReturnType read 7% slower in Chromium in the first run and 6% faster in the
second, and the same as `main` in the run of the build that stands. (A fourth run, of the head the sixth audit
read, `d4b689e4`: the compile route 2.4 times faster in Chromium and in Node, lite's own check 0.98 in both.)

### Found on the way, on `main` too, and no part of this change

- A filter that asks whether an embedded mapping's joined class exists (`$p.firm.addr->exists(...)`,
  `->isNotEmpty()`) fails as a resolver bug where legend-engine answers (`e0`, the clean model).
- The extends merge by property and set named (`x1`): legend-pure compiles a set whose own line joins the set its
  parent's line joins, one naming the set's id and one not, and legend-engine reads the child's line; lite reads
  the parent's.
- A class's property mapped twice (above).
- A class's root set the expansion withholds, for a shape it does not read, is answered from the class's other
  set where it has one.
- A union of a member that joins a class and a member that embeds it reads the joining member's as NULL (the
  sixth audit's own run; not run again here).
