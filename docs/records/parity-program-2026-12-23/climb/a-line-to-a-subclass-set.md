# A property's line that names a subclass's set

**What was wrong.** `owner[e]`, `owner` a `Person` and `e` a set of `Employee`, answered from `Person`'s root set: another
table's rows, with no error, in a projection, a filter and a graph fetch. A line whose join reads a column only the
subclass's table has failed in the database. Found while reading other rows; no corpus service had one.

**Why.** A set was looked up by the class and the id together. An id that names no set of the class fell to the class's
root, and nothing asked whether it names a subclass's (`ClassSources.findSet`).

**What changed.** It does now: the subclass's set is read as the class's, its properties under their own names and under
the names a cast to the subclass (or to a class between the two) reads them. A cast below such a line reads that set,
not the subclass's root.

**Several lines of one property** go to the class's root set, in whatever order they are written, as in legend-engine. A
subclass's set, the root of its own class, was taken for the root there. Which lines are read is decided once, before any
stage of the set's synthesis (`UnionSynthesis.readLines`), and an association's line goes the same road
(`AssociationSynthesis.betweenRoots`). With no line to the root, legend-engine fails and lite refuses by name.

**Left, wrong as before.** Two embedded blocks of one class, `a ( o[e] ), b ( o[p] )`: they share one navigation of `o`, and
both read the root's rows. Legend-engine gives each its own.

**Left, refused as before.** `$x.owner->cast(@Employee).grade` (`subType` is answered); `->subType(@Employee)` in a fetch
tree; and a cast below a property whose class has no set of its own.

**Tests.** `SubclassSetLineIntegrationTest`: to-one, to-many, an association's line, an included mapping's set, a cast to
the subclass and to a class between, a navigation below it, a graph fetch, and two
lines in either order.
