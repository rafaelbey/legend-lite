# Java classes generated from a class model (2026-12-24)

**Direction:** the user, 2026-12-24: "Can we build the world's most expert java pojo generator in the next 2 hours?
Just focus on making it the best pure class to java class gen the world has ever seen. With like all the bells and
whistles java experts expect". Built that day on this page's pull request. Where the build departs from the page
below, **"As built"** at the end says how.

**Signed off:** the user, 2026-12-24: "Land it but put derived properties and constraints and anything else missing as
followup", their answer, in the parity program's coordinating session, to whether to sign this page and land its pull
request as built. That session saw it typed and wrote this line, on the user's "Yes do all" to its doing so.

**In one line:** a command reads a Pure model and writes one plain Java file for each class and enumeration, for a
person to compile in their own Java project.

## The problem

Lite has no such generator, and the user ruled it in (2026-12-23: "generating java pojos from class models that people
can then use in their java project"). Legend-engine's is a Pure program,
`meta::external::language::java::generation::featureBased`. No service, command or build plugin in its repository offers
it to a person; only its own tests and legend-engine's plan generator call it. We ran it, at the pinned release, on the
corpus's classes and those of the projects beside it (3,238 classes, 75 enumerations; two projects it cannot parse
left out):

- **With boxed types** (`Integer`, `Float`) it writes 3,307 files and all compile.
- **With primitive types** 1,058 of the 3,307 files do not compile: it writes `this.getCount() != null` for an `int`.
  Three of its six working tests expect source with that error.
- **It leaves out every association end,** without saying so: a `Person` has no `getFirm()`. The models hold 712
  associations.
- **Its types lose values:** a Pure Integer becomes a 32-bit `Integer`, a Float a single-precision `Float`.
- **It refuses** a class with two supertypes (one in the corpus) and a `StrictTime`. It writes an enumeration value
  named `dark blue` as it stands, which does not compile.

## The rulings it rests on

The parity program (this feature is in scope). Upstream fidelity: each difference below goes in one register row, ruled
by signing this page. The world map: upstream's Pure program is read as the spec, neither ported nor run; lite's
generator is its own Java over the compiled model. The execution tenet: it reads types, never data, so it computes no
value. It changes no ruling.

## The approach

**What a person runs**, a command of the server program, as `load` is:

    legend-lite generate-java --model PATH... --out FOLDER [--only NAME]... [--style bean|constructor]

`--only` takes a class or a package, and brings what its classes refer to. A build runs the command as a step. It writes
nothing if any class is refused, and never overwrites a file it did not write.

**What they get:** Java 8 source that needs no library, in the package the model has (`risk::RiskFactor` is
`risk.RiskFactor`). There are upstream's two styles: `bean` (an empty constructor, getters and setters) and
`constructor` (final fields, one constructor, getters). Both have `equals`, `hashCode` and `toString`.

| In the model | In Java |
|---|---|
| String, Boolean, Integer, Float | `String`, `Boolean`, `Long`, `Double`; always boxed, so an absent value is `null` |
| Decimal, Number | `BigDecimal`, `Number` |
| StrictDate, DateTime, StrictTime | `LocalDate`, `ZonedDateTime`, `LocalTime` |
| Date, which may be a day or a time | `Temporal`, which holds either (upstream: `ZonedDateTime`, which needs a time) |
| `[1]` and `[0..1]`; any other multiplicity | the type; a `List` of it |
| an enumeration | an `enum` |
| one supertype | `extends` |
| several supertypes | `extends` the first; the others' properties are copied in |
| an association | in `bean`, a field, getter and setter on each end, left out of `equals`, `hashCode` and `toString`, which would loop. In `constructor`, left out: two final objects cannot point at each other |
| a milestoned class or property | as upstream: the property once, as declared; no date fields |
| derived properties, constraints, default values | not written; the class's comment names them |
| a relation, a measure, any type not listed | refused, naming the class and property |

A name stays as the model has it, changed only where Java forbids it (`class` becomes `_class`); upstream also turns
`firstURL` into `firstUrl`. Two names that become the same Java name are refused. There is no `@Generated` annotation
(gone from Java since 11) and no Jackson one; a comment names the source class.

**Where it lives:** a package of its own in `core/`, `com.legend.javaclasses`, from the compiled model to file names and
text. It reaches the compiler's model and nothing later; the command in `server/` writes the files. An architecture rule
holds that planning and execution never reach it, so no plan can carry its Java.

## What it will not do

Write a derived property or a constraint in Java (that would be a second evaluator). Read or write JSON, or run queries
from the classes. Offer primitives, `Optional`, records, builders, or a choice of single features. Match upstream's text
or line breaks. A server route, a library call or a Maven plugin can come later, when someone needs one.

## The proof

- **A throwaway prototype** of these rules, on the same models: 3,310 files in each style, generated in under a second,
  and all compile. It refused two classes, each with a relation-typed property. Two source files were left out because
  lite does not compile their models alone: one uses a measure, one a path. It did not write `toString`, the comments or
  the command.
- **The measure, as a test on every pull request:** every corpus class generated in both styles, compiled, loaded, and
  its fields, accessors and constructor checked against the model; the refused classes are a named list.
- **The floor:** upstream's 8 tests. Six have an expected source, compared by shape (members, names, types) with the
  differences above listed; `MODEL_VERSION`, which one of them expects, becomes an option. The two marked to fix expect
  an empty text, so there is nothing to match.
- **Behaviour:** set, get, `equals`, `hashCode` and `toString` run on generated classes, with nulls, lists, a subclass
  and an association that loops.

## Tier and landing

Tier 2 (`core/`). Two pull requests: the generator with its tests, architecture rule and register row; then the command
and its page for users.

## For the user to decide

1. **Number types.** Recommended: `Long` and `Double`. Upstream's `Integer` and `Float` cannot hold every value a query
   returns.
2. **Associations.** Recommended: include them in `bean`. Without them a person cannot walk the model.
3. **Several supertypes.** Recommended: extend the first and copy the rest. The cost is that the object is not an
   instance of the second type in Java. The alternative is to refuse, as upstream does.
4. **The floor by shape, not text.** Recommended, because half of upstream's expected results do not compile.
5. **The command first.** Recommended: it works with any build tool. The alternative is a server route.

## As built (2026-12-24)

The user's direction above replaced this page's "no choice of single features": the generator now has 51 options, each
a row of one registry (`com.legend.javaclasses.Knob`) that the command's help and `docs/JAVA_CLASSES.md` list. The
defaults are this page's recommendations, so the five questions above are now options with a default each:

1. Number types: `integer`, `float`, `decimal`, `number` (default `Long`, `Double`, `BigDecimal`, `Number`).
2. Associations: `associations` (default: in a bean only).
3. Several supertypes: `several-supertypes=copy|refuse`, and `inheritance=interfaces`, which keeps every supertype.
4. The floor by shape: not built yet (below).
5. The command: `legend-lite generate-java`, with `--check` and `--clean`.

**Beyond the page:** records (Java 17), interfaces with implementations, sealed types, builders (a subclass's extends
its superclass's), withers, `Optional` getters, primitives, null and multiplicity checks, nullability annotations
(JSpecify, JetBrains, Jakarta, javax, Checker, custom), Bean Validation, Jackson, Gson and JSON-B annotations,
`Serializable`, `@Generated`, field-name constants, package and type mappings, presets, Java 8, 11, 17 and 21.

**Still as the page says:** it reads types, never data; derived properties and constraints are named in Javadoc and
not written; a relation-typed property is refused by name.

**The proof, as run:** every value of every option, in each style and each way of writing supertypes, compiled at its
Java release (over 400 combinations), once over a model of hard shapes and once over a model of hard names (the
writer's own locals, methods and nested types as properties, the JDK's and the annotation libraries' types as
classes); the generated classes of the tests' own models loaded and used, those with clashing names, defaults, keys
and associations that loop among them; Jackson reading and writing them; all six
presets over the stress corpus, compiled. `//core:javaclasses_test`, on every pull request. The page's measure above
asked for more than this of the corpus: its classes are compiled, not loaded or checked member by member against the
model.

**Not built:** upstream's 8 tests as a floor by shape; the register row of the differences from legend-engine's
generator; the corpus's classes loaded and checked against the model; Lombok output; `module-info.java`. Annotations of libraries other than Jackson are compiled against
declarations that mirror each library's own, not its jar.

## Follow-ups (the user's sign-off, 2026-12-24)

Each is its own pull request after this one; none of them is in it.

1. **Derived properties and constraints written in Java,** which the user named at sign-off. "What it will not do"
   above keeps them out because Java that computes them is a second evaluator, so this one starts with a design of its
   own, for the user, saying how they can be written within the rules.
2. **Upstream's 8 generator tests** as a floor by shape.
3. **The register row** of the differences from legend-engine's generator.
4. **The corpus's classes loaded** and checked member by member against the model.
5. **Lombok output.**
6. **`module-info.java`.**
7. **The annotation libraries' own jars** in the compile check, in place of declarations that mirror them.
