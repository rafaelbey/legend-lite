# A refusal names its feature (step 3 of the plan)

**What was there.** Every refused row's cause was read out of lite's message by a pattern in `parity.py`, so a reworded
message moved rows, and rows of one feature sat under many causes.

**What changed.** `NotImplementedException` takes a `CatalogFeature`, an id of `features.tsv`. It travels as a typed value:
beside the reason a mapping's binding is withheld for (`Withheld`), and as the cause of a refusal raised where a query reads
a property. The test runner's result carries it, the run writes it in a file of its own (`stress-suites-refused.txt`), and
the row's cause is the id. No message is parsed for it.

**The sites that name one:** those the corpus reaches, 50 of its refused rows, by 9 features (13 are named in
all). Nine of `parity.py`'s message patterns went with them, and no row's verdict moved.

**What holds it.** `ErrorShapeGuardrailTest` counts the refusals that name no feature, which only shrink (602 in the core,
664 with the test runner and compatibility); `//scripts/corpus:refusals_test` holds each id to the catalog.

**Found on the way.** A model-to-model transform that calls a function, a derived property of the source or a plain one,
plans when both classes are mapped in one mapping, and is refused when the source is reached through a
`ModelChainConnection` (`RefusalFeatureTest.aTransformOverAChainedSourceNamesIt`; the four `MX_TradeRef` rows).

**What is left.**

- The rows of legend-engine's own Pure tests (`pure_tests.py`), once lane 6's mapping feature tests have landed: their
  verdicts carry no feature yet.
- Refusals that are errors of another type: a function lite does not have (`UnknownFunctionException`), a property's value
  of another type, a quoted CSV cell, a property no set maps.

**Tests.** `RefusalFeatureTest`; the parity rows.
