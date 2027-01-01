# Before and after the relational rules (the PR stacked on #372): every answer that moves, from a run

**Run 2026-12-19.** Two builds of lite answered the same models: PR #372's head (`f16ff7bf0f`) and this
branch. The models: legend-engine's 340 compile cases (this folder's `RESULTS.md`), each asked three ways
(lite's Studio compile route as text, the same route as the PMCD JSON legend-engine wrote for the 338 cases
that have one, and the model's own build, `Compiler.compileModel`); and 91 models written for the rules, each
asked two ways (the text route and the model's own build): the 56 of `BEFORE_AFTER.md` and 35 more, built
from `EngineRelationalRulesTest`'s models by the change each row names. legend-engine 4.145.0 itself compiled
each of the 91, from the same text. The harness that asks lite is `harness/LiteDiff.java.txt`; legend-engine
was run by `harness/EngineJsonBench.java.txt`, on the classpath of the engine runner this record's
`RESULTS.md` used. The 91 models and the script that wrote the tables below were scratch files of the run and
are not in the repository.

- **1200 answers** on each build, of 431 models; **48 differ**, of 22 models.
- **43 go from "compiles" to "refused"**, and legend-engine refuses every one of those models.
- **None goes from "refused" to "compiles"**, and no model legend-engine compiles is newly refused.
- The other 5 are refused on both builds and change their sentence.
- **Every sentence that moves is legend-engine's whole sentence for that model.** None of the 56 models of
  `BEFORE_AFTER.md` moves.

## The 35 models (the text route; the model's own build agrees on every row)

A row in bold moved. "The same" repeats the row above it.

### A property mapping's first join

| Model | legend-engine | PR #372 | this branch |
|---|---|---|---|
| `JOIN_TYPES`: a join type on a chain's second join | compiles | compiles | compiles |
| a single join, typed | refused: "Do not support specifying join type for the first join in the classMapping." | compiles | **refused: "Do not support specifying join type for the first join in the classMapping."** |
| the engine test's call 2: the first join typed, and the second | refused: "Do not support specifying join type for the first join in the classMapping." | compiles | **refused: "Do not support specifying join type for the first join in the classMapping."** |
| the chain that compiles, its first join typed | refused: "Do not support specifying join type for the first join in the classMapping." | compiles | **refused: "Do not support specifying join type for the first join in the classMapping."** |
| a column read through a join | compiles | compiles | compiles |
| the same, the join typed | refused: "Do not support specifying join type for the first join in the classMapping." | compiles | **refused: "Do not support specifying join type for the first join in the classMapping."** |
| a function's argument read through a join | compiles | compiles | compiles |
| the same, the join typed | refused: "Do not support specifying join type for the first join in the classMapping." | compiles | **refused: "Do not support specifying join type for the first join in the classMapping."** |
| a local property read through a join | compiles | compiles | compiles |
| the same, the join typed | refused: "Do not support specifying join type for the first join in the classMapping." | compiles | **refused: "Do not support specifying join type for the first join in the classMapping."** |
| a typed first join on a line inside an embedded mapping | refused: "Do not support specifying join type for the first join in the classMapping." | compiles | **refused: "Do not support specifying join type for the first join in the classMapping."** |
| a typed first join on an association mapping's line | compiles | compiles | compiles |
| an AggregationAware mapping, its main set and its view each reading a column through a join | compiles | compiles | compiles |
| the same, the main set's join typed | refused: "Do not support specifying join type for the first join in the classMapping." | compiles | **refused: "Do not support specifying join type for the first join in the classMapping."** |
| the same, the view's join typed | refused: "Do not support specifying join type for the first join in the classMapping." | compiles | **refused: "Do not support specifying join type for the first join in the classMapping."** |

### An association mapping's lines

| Model | legend-engine | PR #372 | this branch |
|---|---|---|---|
| `FIRM`: an association mapping and an embedded mapping, each line a property of its own | compiles | compiles | compiles |
| `FIRM`, the association mapping's first line naming no end | refused: "Can't find property 'missingAssociationProperty' in association 'model::Employ..." | compiles | **refused: "Can't find property 'missingAssociationProperty' in association 'model::Employ..."** |
| `FIRM`, its second line naming no end | refused: "Can't find property 'missingAssociationProperty' in association 'model::Employ..." | compiles | **refused: "Can't find property 'missingAssociationProperty' in association 'model::Employ..."** |
| `FIRM`, both lines naming one end | compiles | compiles | compiles |
| `FIRM`, the firm milestoned | compiles | compiles | compiles |
| the same, a line naming the milestoned end by its edge point (`firmAllVersions`) | compiles | compiles | compiles |
| `FIRM` (no class milestoned), a line named `firmAllVersions` | refused: "Can't find property 'firmAllVersions' in association 'model::Employment'" | compiles | **refused: "Can't find property 'firmAllVersions' in association 'model::Employment'"** |
| an XStore mapping's line naming no end (a ServiceStore set on one side) | refused: "Can't find property 'nope' in association 'p::PF'" | refused: "XStore line 'nope' matches neither end of association 'p::PF'; mapping=p::M" | refused: "XStore line 'nope' matches neither end of association 'p::PF'; mapping=p::M" |
| the same, the engine test's XStore model | refused: "Can't find property 'nope' in association 'test::Firm_Person'" | refused: "XStore line 'nope' matches neither end of association 'test::Firm_Person'; map..." | refused: "XStore line 'nope' matches neither end of association 'test::Firm_Person'; map..." |

### A mapping line naming a property its class does not have

| Model | legend-engine | PR #372 | this branch |
|---|---|---|---|
| `FIRM`, a line of the firm's set | refused: "Can't find property 'legalNome' in [Firm, LegalEntity, Any]" | refused: "PropertyMapping 'legalNome' references property not declared on class 'model::..." | **refused: "Can't find property 'legalNome' in [Firm, LegalEntity, Any]"** |
| `FIRM`, a line inside the embedded mapping | refused: "Can't find property 'missingEmbeddedProperty' in [Person, Any]" | compiles | **refused: "Can't find property 'missingEmbeddedProperty' in [Person, Any]"** |
| a line inside the embedded mapping naming a property of a supertype's supertype | compiles | compiles | compiles |
| the same class (two supertypes that meet), a property none of them has | refused: "Can't find property 'nope' in [Person, A, C, B, D, Any]" | compiles | **refused: "Can't find property 'nope' in [Person, A, C, B, D, Any]"** |
| a line inside the embedded mapping naming an association's end | compiles | compiles | compiles |
| a line inside the embedded mapping naming a derived property | refused: "Can't find property 'shout' in [Person, Any]" | compiles | **refused: "Can't find property 'shout' in [Person, Any]"** |
| a line inside the embedded mapping naming a property whose class is milestoned | compiles | compiles | compiles |
| the same, by its edge point (`deskAllVersions`) | compiles | compiles | compiles |
| the edge point of a property whose class is not milestoned (`firstNameAllVersions`) | refused: "Can't find property 'firstNameAllVersions' in [Person, Any]" | compiles | **refused: "Can't find property 'firstNameAllVersions' in [Person, Any]"** |
| a line of a set naming a milestoned class's property by its edge point | compiles | refused: "PropertyMapping 'deskAllVersions' references property not declared on class 'm..." | refused: "PropertyMapping 'deskAllVersions' references property not declared on class 'm..." |
| a line of an AggregationAware view's set | refused: "Can't find property 'bookNome' in [TradeFact, Any]" | compiles | **refused: "Can't find property 'bookNome' in [TradeFact, Any]"** |

What the tables show beside the moves:

- **A line of a set naming a milestoned class's property by its edge point is refused, where legend-engine
  compiles it:** as on `main`, in lite's own sentence as before. Inside an embedded mapping, and on an
  association mapping's line, the edge point compiles, as on `main` and on legend-engine.
- **An XStore mapping's line naming no end of its association** is refused on both builds in lite's own
  sentence, where legend-engine says "Can't find property 'nope' in association".
- A typed first join on an association mapping's line compiles, as on legend-engine: it holds the rule of a
  class mapping's lines alone.

## legend-engine's own cases whose answer moves

| Case | Its test, and call | legend-engine | PR #372 | this branch |
|---|---|---|---|---|
| 0035 | `testFaultyRelationalMapping`, 2 | refused: "Can't find property 'propertyMissing' in [Firm, LegalEntity, Any]" | refused: "PropertyMapping 'propertyMissing' references property not declared on class 'm..." | refused: "Can't find property 'propertyMissing' in [Firm, LegalEntity, Any]" |
| 0037 | `testFaultyRelationalMapping`, 4 | refused: "Can't find property 'missingAssociationProperty' in association 'model::Employ..." | compiles | refused: "Can't find property 'missingAssociationProperty' in association 'model::Employ..." |
| 0041 | `testFaultyRelationalMapping`, 8 | refused: "Can't find property 'missingEmbeddedProperty' in [Person, Any]" | compiles | refused: "Can't find property 'missingEmbeddedProperty' in [Person, Any]" |
| 0049 | `testInnerJoinReferenceInRelationalMapping`, 2 | refused: "Do not support specifying join type for the first join in the classMapping." | compiles | refused: "Do not support specifying join type for the first join in the classMapping." |

Each row holds for the text, the JSON and the model's own build.
