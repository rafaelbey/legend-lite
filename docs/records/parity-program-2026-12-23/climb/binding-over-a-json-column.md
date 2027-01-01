# A Binding over a JSON column (8 tests)

**What the rows named.** "A property lite finds no mapping for": a property of a class read through a `Binding`
(`body: Binding b : [db] T.DOC`), 8 tests, two of which stay; `H_IssuerBinding` and `H_IssuerBindingBool` met it
once the test runner gave several stores their data.

**What was missing.** Lite read through no Binding: the set left the property out, so any query of it was refused.

**What changed.** Such a property is the instance whose properties are the document's keys, nested objects too: read from a
relational line, a join's column, a relation function's column and under an embedded mapping, from a semi-structured column
or a text one. It rides the embedded mapping's road (`BoundDocument`), so filters, joins, unions and model-to-model
mappings read it as they read an embedded property.

**What is refused, by name.** Whether the object is there (`isEmpty`, `exists`), and a graph fetch of it: an embedded
instance is there on every row, this one only where its document is (`DocumentInstance`). A model-to-model line that asks
it is refused alike. Also a to-many property, an
enumeration, a class inside itself, `Date` and `Number`, a set with a `~groupBy`, and a Binding whose content is not JSON.

**What is left.** `SD_Flatten` and `SD_FlattenLegs`: a Binding's to-many, one row an element. A set reads a row of its own
table or a joined one's; an element is a row of neither, so it needs a lateral join in the resolver, with its own design.

**Tests.** `BindingMappingIntegrationTest`, `MappingCheckedAsPureTest`.
