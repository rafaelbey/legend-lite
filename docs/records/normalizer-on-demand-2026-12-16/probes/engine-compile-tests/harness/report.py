# SCRATCH: writes engtests/RESULTS.md and engtests/results.tsv from the recorded cases.
import classify as c, collections, json, re
OUT = '<scratch>/engtests'
def eds(n):
    d = {}
    for line in (c.rd(n, 'lite-editions') or '').strip('\n').split('\n'):
        p = line.split('\t'); d[p[0]] = (p[1], p[2] if len(p) > 2 else '')
    return d
def status(n, ext):
    raw = c.rd(n, ext)
    return raw.partition('\n')[0] if raw else ''
MISSING = [  # (group, how to tell from the engine's message)
 ('A. Unknown stereotype or tag on a store element (database, schema, table, column, view)', r"Can't find (stereotype|tag) "),
 ('B. Milestoning column that is not on the table', r'Milestone column '),
 ('C. A relation declared twice in a schema', r'has been found 2 times in the schema'),
 ('D. Runtime: two connections against one store', r'Found 2 connections against store'),
 ('E. Join type given on the first join of a property mapping', r'specifying join type for the first join'),
 ('F. Association or embedded mapping naming a property that does not exist', r"Can't find property 'missing(Association|Embedded)Property'"),
 ('G. Binding transformer rules (primitive property; class outside the binding\'s model unit)', r'Binding transformer can be used|should be included in modelUnit'),
 ('H. Mapping tests inside a mapping (legacy tests and test suites): unknown store, class or element in the test; an empty suite; two assertions',
  r"The store 'test::DB' can't be found|Can't find class 'ClassNotHere'|Can't find the packageable element 'model::domain::Target'|Can't find class 'model::domain::Source'|TestSuites should have at least 1 test|Mapping Tests can only have one assertion"),
 ('I1. M2M (Pure) class mapping with no ~src: property value type or multiplicity (lite types nothing in such a set)', None),
 ('I2. M2M property through an enumeration mapping: the value\'s type against the enumeration mapping\'s source values', None),
 ('I3. M2M class-typed property: the value\'s class against the target set\'s ~src class', None),
 ('J. Root count of a class\'s sets across included mappings (2 sets, 0 roots)', r'is mapped by 2 set implementations and has 0 roots'),
 ('K1. Duplicate enumeration mapping ids (in a mapping and across its includes)', r'Duplicated enumeration mappings found'),
 ('K2. Enumeration mapping mixing source value types', r'Only one type of source value'),
 ('K3. M2M property naming an enumeration mapping that this mapping cannot see', r"Can't find enumeration mapping 'model_IncType2'"),
 ('L. XStore association naming a class mapping id that does not exist', r"Can't find class mapping '(p1|f1)' in mapping"),
 ('M. M2M expression reading a milestoned property without its date', r'is milestoned with stereotypes'),
 ('N. ModelJoin association mapping rules (Boolean result; lambda parameters paired with the association\'s ends)', r'ModelJoin'),
 ('O. Relation function mapping rules (function with arguments; unknown function; not a Relation; unknown primary key column)',
  r'Relation mapping function|someRelationFunction__Relation_1_|Primary key column'),
]
I1 = {142, 143, 144, 145, 146}; I2 = {263, 264, 265}; I3 = {148, 311, 312, 315}
def missing_group(r):
    if r['n'] in I1: return MISSING[8][0]
    if r['n'] in I2: return MISSING[9][0]
    if r['n'] in I3: return MISSING[10][0]
    for g, pat in MISSING:
        if pat and re.search(pat, r['em']): return g
    return 'UNGROUPED'
def stricter_group(r):
    m = r['lt'][1]
    if 'array_size' in m: return "Feature lite lacks: the engine dynafunction 'array_size' (array lambdas over semi-structured columns)"
    if 'duplicate column' in m: return 'LITE CRASHES (HTTP 500, IllegalArgumentException): a view with one column name mapped twice (the engine accepts with a warning)'
    if 'does not join the table' in m: return 'Lite stricter: an association mapping\'s join chain that does not start at the source set\'s table (the engine accepts with a warning)'
    if 'not in scope' in m: return 'Lite refuses: a view\'s ~filter taken from another database, reading a table that is not among the view\'s own'
    if "Can't find table 'tableNameInQuotes.With.Dots'" in m: return 'Lite bug: a quoted table name containing dots is not found'
    if 'Variant' in m: return 'Feature lite lacks: a Binding on a relation function mapping\'s property (a Variant column read as a class)'
    if 'Mass~Kilogram' in m: return 'Feature lite lacks: unit types (a Measure\'s unit as a property type)'
    return 'UNGROUPED'
DIFFERENT_CAUSE = {4: "lite refuses for 'array_size' (not supported), not for the engine's reason", 5: "lite refuses for 'array_size' (not supported), not for the engine's reason",
  73: "lite refuses the Binding itself (Variant read as a class), not the unknown Binding", 274: "lite reports the property's type (String for ui::Dog); the engine the unknown class mapping id",
  278: "lite refuses every M2M binding routed to a non-root set (unsupported); the engine the unknown set id", 287: "lite refuses every M2M binding routed to a non-root set (unsupported); the engine the unknown set id",
  158: "lite reports a typing error inside the XStore expression; the engine that it does not return Boolean[1]", 159: "lite reports a multiplicity error; the engine that the XStore expression does not return Boolean[1]",
  328: "lite reports the column read on an Integer; the engine that the function does not return a Relation"}
rows = c.rows
for r in rows:
    r['eds'] = eds(r['n'])
    if r['klass'] == 'ENGINE ACCEPTS, LITE REFUSES' and status(r['n'], 'lite-text') == '500': r['klass'] = 'ENGINE ACCEPTS, LITE CRASHES (HTTP 500)'
    r['group'] = missing_group(r) if r['klass'] == 'ENGINE REFUSES, LITE ACCEPTS' else (stricter_group(r) if r['klass'].startswith('ENGINE ACCEPTS, LITE') else (DIFFERENT_CAUSE.get(r['n'], '') if r['klass'] == 'both refuse' else ''))
def t(s): return (s or '').replace('\t', ' ').replace('\n', ' || ')
with open(OUT + '/results.tsv', 'w', encoding='utf-8') as f:
    f.write('\t'.join(['case', 'test_class', 'test_method', 'call', 'test_expects', 'engine_verdict', 'engine_message', 'engine_warnings',
                       'lite_route_text_status', 'lite_route_text_message', 'lite_route_json_status', 'lite_route_json_message',
                       'lite_check_ENGINE_mode', 'lite_check_PURE_mode', 'lite_check_LITE_mode', 'class', 'group_or_note']) + '\n')
    for r in rows:
        e = r['eds']
        f.write('\t'.join([str(r['n']), r['cls'], r['method'], r['idx'], r['exp'], r['ev'], t(r['em']), t(r['warn']),
                           status(r['n'], 'lite-text'), t(r['lt'][1]), status(r['n'], 'lite-json') or 'not sent (the engine cannot parse the text)', t(r['lj'][1]),
                           *[('accepts' if e[k][0] == '0' else 'refuses: ' + t(e[k][1])) for k in ('ENGINE', 'PURE', 'LITE')], r['klass'], t(r['group'])]) + '\n')
short = {'TestRelationalCompilationFromGrammar': 'Relational', 'TestMappingCompilationFromGrammar': 'Mapping'}
klasses = ['both accept', 'both refuse', 'ENGINE REFUSES, LITE ACCEPTS', 'ENGINE ACCEPTS, LITE REFUSES', 'ENGINE ACCEPTS, LITE CRASHES (HTTP 500)']
cnt = collections.Counter((r['klass'], short[r['cls']]) for r in rows)
L = []
L.append('# legend-engine 4.145.0\'s own mapping compile tests through lite\'s engine route\n')
L.append('SCRATCH record, 2026-12-19. Nothing here is recalled: every engine verdict is this run\'s, by the real compiler.\n')
L.append('## What was run\n')
L.append('- The tests: `TestRelationalCompilationFromGrammar.java` and `TestMappingCompilationFromGrammar.java` of `finos/legend-engine`, tag `legend-engine-4.145.0`, compiled unchanged against a recording stand-in for their base class (`engtests-harness/.../TestCompilationFromGrammar.java`), which writes down each `test(...)` call and compiles the model with the real engine exactly as the real base class does (parse, re-serialize where no error is expected, `Compiler.compile(..., DeploymentMode.TEST, ...)`). The two resource files two tests read (`localCrossStoreJoins.pure`, `localCrossStoreJoinsWMilestoning.pure`) come from the same tag.')
methods = [l.split('\t') for l in open(c.D + '/methods.tsv', encoding='utf-8').read().strip('\n').split('\n')]
own = sum(1 for m in methods if m[2] == 'own'); inh = len(methods) - own
L.append('- %d test methods ran (%d declared in the two files: 77 + 75; %d inherited `testDuplicatedElement`), making **%d `test(...)` calls** (cases). No method stopped early; none uses `partialCompilationTest`.' % (len(methods), own, inh, len(rows)))
ee = sum(1 for r in rows if r['exp'] == 'expects-error'); eo = len(rows) - ee
L.append('- The real engine agrees with every test on this build: %d cases expect an error and get it, each message starting with the expected text; %d expect a clean compile and get it (%d of those with warnings).' % (ee, eo, sum(1 for r in rows if r['warn'].strip())))
L.append('- Lite: `jvm-f333b.jar` (main at `fa6a5faa`), Studio\'s compile route `EdgeBoundary.pureV1("/api/pure/v1/compilation/compile")`, each case sent twice: as text (`{"_type":"text","code":...}`) and as the PMCD JSON the engine\'s mapper writes (no source positions, no nulls). **The two forms gave the same verdict in all %d cases sent both ways** (%d cases have no JSON: the engine\'s parser refuses the text). The route\'s verdict equals `Compiler.compileFailures(text, LEGEND_ENGINE, Edition.ENGINE)` in every case.' % (sum(1 for r in rows if r['lj'][0] != 'NONE'), sum(1 for r in rows if r['lj'][0] == 'NONE')))
L.append('- For diagnosis only, each case also went through lite\'s check in its PURE and LITE modes (columns of `results.tsv`).\n')
L.append('## Counts\n')
L.append('| Class | Relational file | Mapping file | Total |\n|---|---|---|---|')
for k in klasses:
    a, b = cnt[(k, 'Relational')], cnt[(k, 'Mapping')]
    L.append('| %s | %d | %d | %d |' % (k, a, b, a + b))
L.append('| all cases | %d | %d | %d |\n' % (sum(1 for r in rows if short[r['cls']] == 'Relational'), sum(1 for r in rows if short[r['cls']] == 'Mapping'), len(rows)))
L.append('Lite never fails to parse a model the engine parses. Lite returned HTTP 500 for 3 cases (below).\n')
miss = [r for r in rows if r['klass'] == 'ENGINE REFUSES, LITE ACCEPTS']
L.append('## Engine refuses, lite accepts: the checks lite\'s engine mode is missing (%d cases, %d test methods)\n' % (len(miss), len({(r['cls'], r['method']) for r in miss})))
L.append('%d of the %d are accepted by lite in all three modes; the two its LITE mode refuses are marked.\n' % (sum(1 for r in miss if r['eds']['LITE'][0] == '0'), len(miss)))
for g, _ in MISSING:
    rs = [r for r in miss if r['group'] == g]
    if not rs: continue
    L.append('### %s (%d cases, %d tests)\n' % (g, len(rs), len({(r['cls'], r['method']) for r in rs})))
    for r in rs:
        note = '' if r['eds']['LITE'][0] == '0' else ' (lite\'s LITE mode refuses: `%s`)' % r['eds']['LITE'][1][:160]
        L.append('- case %d, `%s.%s` call %s. Engine: `%s`. Lite: 200 OK%s' % (r['n'], short[r['cls']], r['method'], r['idx'], r['em'].split('\n')[0][:330], note))
    L.append('')
ung = [r for r in miss if r['group'] == 'UNGROUPED']
assert not ung, ung
L.append('Probes beside the tests (`engtests-probes/`, engine verdicts in `engtests-probes-engine/`), to see what group I is: a Pure set WITH `~src` whose primitive property gets a wrong type or multiplicity is refused by both (probes 1 to 3); a Pure set with NO `~src` is not typed by lite at all, in any mode (probe 4: `lastName : \'a\' + 1 + $src.nothing` compiles in lite); an enumeration-mapped property is not checked against the enumeration mapping\'s source values even with `~src` (probe 5: the engine refuses, lite accepts).\n')
stricter = [r for r in rows if r['klass'].startswith('ENGINE ACCEPTS, LITE')]
L.append('## Engine accepts, lite refuses or crashes: valid models lite turns away (%d cases, %d test methods)\n' % (len(stricter), len({(r['cls'], r['method']) for r in stricter})))
gs = collections.OrderedDict()
for r in stricter: gs.setdefault(r['group'], []).append(r)
for g, rs in gs.items():
    L.append('### %s (%d cases)\n' % (g, len(rs)))
    for r in rs:
        w = (' Engine warning: `%s`.' % r['warn'].split('\n')[0][:200]) if r['warn'].strip() else ''
        L.append('- case %d, `%s.%s` call %s. Lite (%s): `%s`.%s' % (r['n'], short[r['cls']], r['method'], r['idx'], status(r['n'], 'lite-text'), r['lt'][1][:260], w))
    L.append('')
both = [r for r in rows if r['klass'] == 'both refuse']
diff = [r for r in both if r['group']]
L.append('## Both refuse (%d cases); %d where lite\'s message names a different cause\n' % (len(both), len(diff)))
for r in diff:
    L.append('- case %d, `%s.%s` call %s: %s. Engine: `%s`. Lite: `%s`' % (r['n'], short[r['cls']], r['method'], r['idx'], r['group'], r['em'].split('\n')[0][:220], r['lt'][1][:220]))
L.append('\nThe other %d name the same fault in other words (lite gives the element\'s line where the engine gives the reference\'s span). `testDuplicatedClassMappingIds` calls 2 to 5: the engine words a duplicated set id as a root-count error; lite says "Duplicated class mappings found with ID".\n' % (len(both) - len(diff)))
warn = [r for r in rows if r['warn'].strip()]
wa = [r for r in warn if r['klass'] == 'both accept']
L.append('## Warnings\n')
L.append('The engine accepts %d cases with warnings (defects). Lite accepts %d of them and reports none of the warnings (`"defects":[]` every time), and refuses or crashes on the other %d (above). The warning kinds lite does not report: an association mapping\'s join that does not contain the source table or does not reach the target table; a set id that is not a subtype of the property\'s type; unknown source or target set id in an association mapping; a join expected / a data-type property mapped to a join / a class property mapped to a column; a set id not found in the mapping; an enumeration property with no enumeration mapping; duplicate filter names, join names, column definitions in a table; `sqlNull()` in a join condition; XStore with mapping ids (discouraged).\n' % (len(warn), len(wa), len(warn) - len(wa)))
L.append('## Files\n')
L.append('- `engtests/results.tsv`: one row a case (the engine\'s verdict, message and warnings; lite\'s route answer for text and for JSON; lite\'s check in each mode; the class and group).')
L.append('- `engtests-cases/NNNN.*`: each case\'s model (`.pure`), the JSON sent (`.json`), the test\'s expected error (`.expected`), the engine\'s answer (`.engine`, `.engine-warnings`), lite\'s answers (`.lite-text`, `.lite-json`, `.lite-editions`); `methods.tsv` lists the test methods.')
L.append('- `engtests-harness/`: the recording base class, `RunEngineTests.java`, `EngineProbe.java`, `lite/LiteProbe.java`, `lite/LiteEditions.java`, `classify.py`, `report.py`.')
open(OUT + '/RESULTS.md', 'w', encoding='utf-8').write('\n'.join(L) + '\n')
print('written', len(rows), 'rows')
for g, _ in MISSING:
    rs = [r for r in miss if r['group'] == g]
    print(len(rs), len({(r['cls'], r['method']) for r in rs}), g)
for g, rs in gs.items(): print(len(rs), g)
print(collections.Counter(r['klass'] for r in rows))
