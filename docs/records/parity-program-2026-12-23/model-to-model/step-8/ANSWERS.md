# What a mapping written in Pure does: Pure, legend-engine and lite (2026-12-29)

42 shapes of a mapping's line, each asked of legend-pure 5.99.0 (`//tools/reference:pure_ask`), legend-engine 4.145.0
(`//tools/engine-runner:testable`, a service over the mapping) and lite (#727's code), from one JSON document of three
people. Asked to find what keeps a project's mappings in Pure (the user, 2026-12-29: "the big chunky important use
cases are still in Pure and cannot move to engine bc it doesn't support ^Class and possibly other things").

**right:** Pure's answer. **wrong:** an answer that is not Pure's, with no error. **fails inside:** an error from the
engine's own code, not a refusal. **refused:** lite's refusal by name. **answers:** an answer where Pure refuses the mapping.

## What it shows

- **Legend-engine runs `^Class` in a line only in its plainest forms.** It gives a wrong value, with no error, where a
  value inside the made object is worked out with an operator (`first + ' ' + last` gives `first`; `id * 10 + n` gives
  `id`), and fails inside on a made object that holds a source's object, a copy, a set whose line reads a made object,
  and a class no set maps. 10 of the 19 forms are right.
- **Lite refuses every fetched form of it** (17 of 19), so a made object is also the largest thing lite lacks of what
  legend-engine does here.
- **Beside `^Class`, legend-engine answers nearly all Pure does:** of the 17 small programs it fails on two (a function
  given a function, `match`). Lite refuses six that both answer: a function that calls itself, `fold`, `match`, the
  first of a sorted list, `at()`, and an enumeration's value by its name.
- **Two things Pure's older executor does differently are not copied:** it refuses a line's object whose class has no
  set, which lite and legend-engine hand on as it is; and it fills a property that has no line from the source's
  property of the same name, which lite leaves empty and legend-engine refuses.

### An object made in a line

| | The line | Pure | Legend-engine | Lite |
|---|---|---|---|---|
| new its class mapped | `o: ^ask::O(n = $src.first)` | right | right | refused |
| new its class not mapped | `o: ^ask::O(n = $src.first)` | does not compile | fails inside | refused |
| new its class mapped from another | `o: ^ask::Raw(r = $src.first)` | right | right | refused |
| new only for some | `o: if($src.age->isEmpty(), \|[], \|^ask::O(n = $src.first))` | right | right | refused |
| new a list of them | `l: $src.orders->map(x\|^ask::O(n = $x.item, q = $x.qty * 2))` | right | **wrong** | refused |
| new a list written out | `l: [^ask::O(n = $src.first), ^ask::O(n = $src.last)]` | right | right | refused |
| new inside a new | `o: ^ask::O(n = $src.first, in = ^ask::I(v = $src.last))` | right | right | refused |
| new holds a source object | `o: ^ask::Mid(n = $src.first, f = $src.firm)` | right | fails inside | refused |
| new by a function | `o: ask::mk($src)` | right | **wrong** | refused |
| new a copy changed | `f: $src.firm->map(x\|^$x(city = 'moved'))` | right | fails inside | refused |
| new read at once | `v: ^ask::O(n = $src.first).n` | right | right | right |
| new as the set source | `os: $src.orders` | right | fails inside | right |
| new value computed | `o: ^ask::O(n = $src.first + ' ' + $src.last)` | right | **wrong** | refused |
| new value constant | `o: ^ask::O(n = 'fixed')` | right | right | refused |
| new value by a function | `o: ^ask::O(n = $src.first->toUpper())` | right | right | refused |
| new value a number worked out | `o: ^ask::O(q = $src.id * 10 + $src.orders->size())` | right | **wrong** | refused |
| new then its set works on it | `o: ^ask::O(n = $src.last)` | right | right | refused |
| new with a list inside | `o: ^ask::O(n = $src.first, its = $src.orders->map(x\|^ask::I(v = $x.item)))` | right | right | refused |
| new of a subclass | `o: ^ask::Big(n = $src.first, more = $src.last)` | does not compile | answers | refused |

### A line that is a small program

| | The line | Pure | Legend-engine | Lite |
|---|---|---|---|---|
| fn of the source | `v: ask::label($src)` | right | right | right |
| fn of several statements | `v: ask::label2($src)` | right | right | right |
| fn that calls itself | `v: ask::fact($src.id)` | right | right | refused |
| fn given a function | `v: ask::twice({x: String[1]\|$x + '!'}, $src.first)` | right | fails inside | right |
| fold | `v: $src.orders->fold({o, a\|$a + $o.qty}, 0)` | right | right | refused |
| match a value | `v: $src.age->match([a: Integer[1]\|if($a > 18, \|'adult', \|'minor'), a: Integer[0]\|'unknown'])` | right | fails inside | refused |
| a map looked up | `v: newMap([pair('Ann', 'A'), pair('Bob', 'B')])->get($src.first)` | right | right | right |
| sorted first of a list | `v: $src.orders->sortBy(o\|$o.qty)->first().item` | right | right | refused |
| a list filtered and joined | `v: $src.orders->filter(o\|$o.qty > 1)->map(o\|$o.item)->joinStrings('+')` | right | right | right |
| a list at a place | `v: if($src.orders->size() > 1, \|$src.orders->at(1).item, \|[])` | right | right | refused |
| a list made unique and sorted | `vs: $src.tags->concatenate($src.tags)->removeDuplicates()->sort()->reverse()` | right | right | right |
| text split and format | `v: format('%s-%d', [$src.first->toUpper()->substring(0, 2), $src.id])` | right | right | right |
| a date worked on | `v: $src.joined->adjust(1, DurationUnit.MONTHS)->cast(@StrictDate), y: $src.joined->year()` | right | right | right |
| an enumeration to text and back | `v: $src.kind->toString(), e: extractEnumValue(ask::Kind, if($src.id == 1, \|'GUEST', \|'STAFF'))` | right | right | refused |
| let inside a lambda | `v: $src.orders->map(o\|let d = $o.qty * 2; $o.item + ':' + $d->toString();)->joinStrings(',')` | right | right | right |
| an if between two functions | `v: if($src.age->isEmpty(), \|ask::young($src), \|ask::old($src))` | right | right | right |
| a value through two objects | `v: $src.firm->map(f\|$f.name + ' in ' + $f.city)->first()` | right | right | right |

### Objects handed on

| | The line | Pure | Legend-engine | Lite |
|---|---|---|---|---|
| object with no line | `` | right | fails inside | **differs** |
| object handed on its class not mapped | `f: $src.firm` | does not compile | answers | answers |
| objects chosen by a filter | `os: $src.orders->filter(o\|$o.qty > 1)` | right | right | right |
| object chosen by an if | `o: if($src.id == 1, \|$src.orders->at(0), \|$src.orders->filter(x\|$x.qty > 20)->first())` | right | right | refused |
| objects sorted and cut | `os: $src.orders->sortBy(o\|$o.item)->take(1)` | right | right | right |
| objects from a function | `os: ask::big($src)` | right | right | right |
