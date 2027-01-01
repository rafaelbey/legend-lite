# An association of a set that extends another, in an included mapping

**What named it.** `CM_Two_ExtendsOwn_Included_Association` and its neighbours, of the class-mapping generator (166 to 185
models): "property 'id' of class 'Person' has no binding".

**What was wrong.** A mapping that includes another copies up the sets an association's line is written for, and its class's
root, to put the line on them. The copy was of the set as it is written. A set that extends another writes only its own
lines, so the copy had none of the properties it inherits.

**What changed.** The copy is of the whole set, with what it takes from the set it extends.

**Left, refused.** A line to the set that is extended (`staff[f, p]`), read for a property only the extending root maps:
legend-engine reads what `p` maps from `p` and the rest from the root. It is the same in one mapping, with no include.

**Tests.** `IncludedExtendingSetTest`: from the extending set, its own property, an inherited one and the association's; to
it; a filter through the association; an absent end.
