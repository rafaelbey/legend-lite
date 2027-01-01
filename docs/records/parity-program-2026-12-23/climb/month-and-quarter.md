# A mapping's `month` and `quarter` are numbers (no corpus test)

Found by the sweep of mapping functions over null columns, and wrong on every row: an Integer property mapped to
`month(T.D)` answered the text `June`. `quarter(T.D)` was read in the same way.

Pure's `month` and `quarter` answer enumerations; a mapping's functions of those names are SQL's numbers, and lite read
them as Pure's. Legend-engine 4.145.0 answers 8 and 3 for August 15th, whatever the property's type. `monthName`, which
lite refused, is the name, and `dayOfWeek` was right.

**Test.** `DatePartMappingIntegrationTest`.
