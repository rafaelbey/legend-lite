#!/usr/bin/env python3
"""entry_points.py [LAYER] MAIN.members OVERLAY.members CENSUS.json TESTONLY.txt REACH_DIR OUT_DIR [MAIN.bodies
OVERLAY.bodies OVERLAY_CENSUS.json SWAP_DIFFERENCES.tsv]: writes a layer's gate's tables (bar item 5). LAYER is the
parser when none is named (docs/rust-port/PARSER_ENTRY_POINTS.md says what its three tables mean and how each input
is made); `sql` writes SQL generation's (docs/rust-port/SQL_ENTRY_POINTS.md; the four further inputs are its own --
see THE SQL LAYER below). The parser's:

  OUT_DIR/PARSER_ENTRY_POINTS.tsv  every public class of main's parser layer and every public constructor, method and
                                   field of it (LayerMembers over main's jars), each with its DISPOSITION
  OUT_DIR/PARSER_REACH.tsv         every class of the layer, public or not, with who reaches it under the swap
  OUT_DIR/PARSER_IDE_REACH.tsv     THE LIST "out of scope: ide, server stage" (ruling 64): every (com.legend.ide class ->
                                   class / member of main's layer) the package links or enters; the two tests hold it exact

Inputs: MAIN.members / OVERLAY.members = LayerMembers' lines over core/libparser.jar + core/liblexer.jar and over the
overlay's jars; CENSUS.json = layer_census.py's constant-pool census of main's first-party jars (who LINKS a member);
TESTONLY.txt = `bazel query 'attr(testonly, 1, //...)'`; REACH_DIR = reach_report.py's output over a swapped full run
(who ENTERS a class). Nothing here is written by hand but the three maps below.
A product class outside com.legend.ide that links or reaches a class of the layer which is neither a shadow nor one of
the hand-off's own types is a FAULT (the row says OPEN / PRODUCT and the script exits 1): there is no such row today."""
import sys, json, os, re, collections
from layers import LAYERS, layer_arg

LAYER = layer_arg(sys.argv); SQL = LAYER == 'sql'
PACKAGES = LAYERS[LAYER]['packages']; OVERLAY_JARS = LAYERS[LAYER]['overlay']; T = LAYERS[LAYER]['tables']
main_f, overlay_f, census_f, testonly_f, reach_dir, out_dir = sys.argv[1:7]

# THE HAND-OFF'S OWN TYPES (kind iv): classes of main's layer the overlay itself names -- loaded from MAIN'S jar under
# the swap by design, each measured as reached from an overlay class (REACH_ORIGINS' kind `overlay`), plus the records
# and constants that travel inside them. Exact: the guard allows these and no other.
SHARED = {} if SQL else {
    'com.legend.parser.GrammarLevel': 'the dialect every door takes (an enum)',
    'com.legend.parser.ParseException': 'the error every door throws; built by the overlay from the Rust error',
    'com.legend.lexer.TokenStream': "the token entries' parameter: the caller's tokens, read by the overlay and packed for Rust",
    'com.legend.lexer.TokenStream$SectionHeader': "TokenStream's record; PmcdParser.requireCleanHeader's parameter",
    'com.legend.lexer.TokenStream$SkippedSection': "TokenStream's record",
    'com.legend.lexer.TokenType': "TokenStream's token kinds (an enum), mapped to Rust's by name",
    'com.legend.lexer.Token': "TokenStream's element record",
    'com.legend.parser.OverlayElementSink': 'the sink the model door hands an overlay grammar (SPI plumbing, no parsing)',
}
# the Rust door behind each overlay member (the overlay's sources say so; ParserEntryPointsTest holds that the
# overlay's jar has the member)
DOORS = {} if SQL else {
    ('PmcdParser', 'parse'): 'RustParsers.model -> lite-ffi `model` -> lite_front::doors::pmcd',
    ('PmcdParser', 'parseModel'): 'RustParsers.model -> lite-ffi `model` -> lite_front::doors::pmcd (engine level)',
    ('PmcdParser', 'parseDocument'): 'RustParsers.document -> lite-ffi `document` -> lite_front::doors::document_with_overlays',
    ('PmcdParser', 'parseElements'): "RustParsers.model -> lite-ffi `model` -> lite_front::doors::pmcd; the records emitted by main's ProtocolEmitter.emitElements (not shadowed)",
    ('PmcdParser', 'parseSections'): 'RustParsers.sections -> lite-ffi `sections` -> lite_front::probes::sections',
    ('PmcdParser', 'requireCleanHeader'): "the overlay's own check over TokenStream.SectionHeader (no parsing; main's words)",
    ('SpecParser', 'parse(Ljava/lang/String;'): 'RustParsers.spec -> lite-ffi `spec` -> lite_front::doors::spec',
    ('SpecParser', 'parse(Lcom/legend/lexer/TokenStream;'): 'RustParsers.tokenEntry -> lite-ffi `tokenSpec` -> lite_front::probes::token_entry',
    ('SpecParser', 'parseTestValue'): 'RustParsers.tokenEntry -> lite-ffi `tokenTestValue` -> lite_front::probes::token_entry',
    ('SpecParser', 'parseLambda'): 'RustParsers.lambda -> lite-ffi `lambda` -> lite_front::doors::lambda_at',
    ('SpecParser', 'lambdaJson'): 'RustParsers.lambdaJson -> lite-ffi `lambdaJson` -> lite_front::doors::lambda_json',
    ('SpecParser', 'parseCodeBlock(Ljava/lang/String;'): 'RustParsers.block -> lite-ffi `block` -> lite_front::doors::block',
    ('SpecParser', 'parseCodeBlock(Lcom/legend/lexer/TokenStream;'): 'RustParsers.tokenEntry -> lite-ffi `tokenBlock` -> lite_front::probes::token_entry',
    ('SpecParser', 'parseInstanceData'): 'RustParsers.tokenEntry -> lite-ffi `tokenInstanceData` -> lite_front::probes::token_entry',
    ('SectionGrammarRegistry', 'lookup'): 'RustParsers.builtInSections -> lite-ffi `builtInSections` -> lite_front::probes::built_in_sections (+ the ServiceLoader overlays)',
    ('SectionGrammarRegistry', 'all'): 'RustParsers.builtInSections -> lite-ffi `builtInSections` -> lite_front::probes::built_in_sections (+ the ServiceLoader overlays)',
}
# OUT OF SCOPE: IDE, SERVER STAGE (ruling 64; the coordinator, 2026-12-22, stage G step G5 round 4): com.legend.ide (main's
# incremental document parse) is the SERVER stage's, out of the parser layer. What it reaches of main's parser Java is
# listed, not twinned; the list is exact and guarded both ways.
IDE = '\0 no such package' if SQL else 'com.legend.ide.'   # SQL generation has no product package out of scope
IDE_WHY = ("ide, server stage: main's com.legend.ide reaches it under the swap and no other product code does; the package"
           " is the server stage's, out of the parser layer (ruling 64; the coordinator, 2026-12-22); no Rust twin")
IDE_REACH = 'ide-server-stage'
RECORD = "the record's own member (the overlay's record of the same name; filled from the door's answer)"

def read(p):
    return [l.rstrip('\n').split('\t') for l in open(p) if l.strip()]

main = read(main_f); overlay = {(r[0], r[1], r[2], r[3], r[4]) for r in read(overlay_f)}
overlay_classes = {r[0] for r in overlay}
testonly_names = {l.strip().rpartition(':')[2] for l in open(testonly_f) if l.startswith('//')}
census = json.load(open(census_f)); jar_of = census['jar_of']

# ── THE SQL LAYER (stage S, step S2; docs/rust-port/SQL_ENTRY_POINTS.md) ────────────────────────────────────────────
# Nothing of its table is written by hand but SHARED_WHY, SHARED_CALL, FIELD_DOORS and NOTES: the shared types are the classes of
# main's layer the overlay's jars name and do not shadow (OVERLAY_CENSUS.json: layer_census.py over the overlay's
# jars); a twin's Rust door and a shared member's body are read from the class files (MAIN.bodies / OVERLAY.bodies:
# LayerMembers' `bodies`); a member a shadow lacks is held to core_rust/swap/sql/SWAP_DIFFERENCES.tsv.
SHARED_WHY = {
    'SqlDialect': "the interface every shadow implements and main's product code calls through; its nested records and enum are the values the calls carry",
    'HostOperation': "the host-side operations main's planner builds (records, a sealed family): RustDialectJson writes them to the seam",
    'HostOperations': "the interface over a dialect's host operations: com.legend.ffi.RustDialect answers it over the seam",
    'RenderedStatement': "the rendered statement's carrier (text, binds, regions): com.legend.ffi.RustDialect builds it from the seam's answer",
    'RaiseSite': "a raise's place in a statement (a record): built from the seam's answer",
    # (CatalogModel: SHADOWED since stage S step S4, 2026-12-29 -- its Database writer puts dialect-dependent text
    # together, so it is the layer's: the overlay's shadow answers by the seam's catalogModel.* ops; and, since
    # 2026-12-30, a dialect that is not the layer's own by main's logic carried in the shadow: MIRROR below)
    'CatalogType': "a catalog type's reading (a record, its four factories, the enum Read): no text is written; the constructor checks that read / declared / conversion / reason agree. Under the swap RustDialect / RustDialectProvider build it from the seam's answer and main's CatalogModel reads it",
    'Lexicon': "a dialect's quote character and reserved words (a record): its constructor copies the set unmodifiable and nothing else; no text is written. Under the swap DuckDb.LEXICON is built by RustDialectProvider from the seam's answer",
}
# who called each shared type shared (the list of bar item 5, "met with list"): written into SQL_SHARED_REACH.tsv's head
SHARED_CALL = {
    'SqlDialect': "the coordinator, S2 answer 1",
    'HostOperation': "the coordinator, S2 answer 1",
    'HostOperations': "the coordinator, S2 answer 1",
    'RenderedStatement': "the coordinator, S2 answer 1",
    'RaiseSite': "the coordinator, S2 answer 1",
    'CatalogType': "the coordinator, S3 call 4 (2026-12-24): LISTED SHARED; flagged for the owner's ruling",
    'Lexicon': "the coordinator, S3 call 4 (2026-12-24): LISTED SHARED; flagged for the owner's ruling",
}
# a shared type's method is "no logic beyond the carrier" up to this many instructions (an accessor, a plain constructor)
CARRIER_INSTRUCTIONS = 8
# the overlay's public constants, each with where its value comes from (the overlay's sources)
FIELD_DOORS = {
    ('DuckDb', 'CATALOG_REFUSED'): 'RustDialects.catalogRefused -> lite-ffi `lite_dialect`',
    ('DuckDb', 'CATALOG_TYPES'): 'RustDialects.catalogTypes -> lite-ffi `lite_dialect`',
    ('DuckDb', 'LEXICON'): 'RustDialects.lexicon -> lite-ffi `lite_dialect`',
    ('H2', 'PRODUCT_SETTINGS'): "the overlay's own constant (main's two settings, as records of main's SqlDialect.Setting): no Rust call",
    ('H2', 'SESSION_SETUP'): "the Rust H2 dialect's sessionSetup -> lite-ffi `lite_dialect`",
}
# a class's note in the reach table, with the test class whose entries it is about (checked against the reach run)
NOTES = {
    'com.legend.sql.dialect.SelectMerge': ('SelectMergeQueriedOperandsTest', "origin test: 2 cases of SelectMergeQueriedOperandsTest (selectLayersNeverLiftsAWindowUnderAListRead, aWindowReadThroughAListOperationStaysALevelWhereTheListIsAQuery) pass under the swap through MAIN'S SelectMerge / SelectLayers fed the shadow's OPERANDS_IN_A_QUERY (the Rust library's set): kept, not counted as checks of Rust"),
    'com.legend.sql.dialect.SelectLayers': ('SelectMergeQueriedOperandsTest', "origin test: the same 2 cases of SelectMergeQueriedOperandsTest, through MAIN'S SelectLayers fed the shadow's OPERANDS_IN_A_QUERY (the Rust library's set)"),
}
RUST = ' -> com.legend.ffi.RustDialect* -> lite-ffi `lite_dialect` -> rust/lite-dialect'
# THE MIRROR (stage S step S4, the coordinator's call 2, 2026-12-30): a shadow's methods of this prefix are main's logic
# carried as Java for a dialect that is NOT the layer's own (another SqlDialect implementation, a subclass answering for
# itself), which main's class answers by asking the object it is given. They are not a door to Rust and what they call
# of SqlDialect is the GIVEN object, never a delegate: a door's row says so apart, with their instructions.
MIRROR = 'asMains'
# THE MIRROR'S LISTED EXCEPTION to "no default of SqlDialect runs under the swap" (S4, 2026-12-31): the mirror asks the
# object it is given, so for a dialect that is Java and leaves one of THESE TWO methods to the interface, main's default
# body runs, entered from the overlay's CatalogModel -- as it does under main's own CatalogModel. Listed, as its own row
# kind (MIRROR_DEFAULT), only when ALL hold: the member is one of the two AND the mirror's bytecode calls it; the only
# origin that is not a test is the overlay's class CatalogModel itself; and every object the default was entered on is
# of a class that is NONE of the twelve dialect shadows and of no jar of the overlay's (the agent records a default's
# receiver class and where it comes from; a run whose report has no receivers -- an older agent's -- gets no exception). Any other default under the swap, these two from
# any other origin, or on one of the twelve, is the FAULT it was.
MIRROR_ASKS = ('bareNameReaches', 'catalogType')
MIRROR_DEFAULT = 'a default, run under the swap by THE MIRROR only'
sql_faults = []; sql_warnings = []
if SQL:
    main_keys = {tuple(r) for r in main}
    main_bodies_f, overlay_bodies_f, overlay_census_f, differences_f = sys.argv[7:11]
    P = 'com.legend.sql.dialect.'
    def read_bodies(p):
        exact = {}; by_name = collections.defaultdict(set); supers = {}
        for cls, name, desc, n, calls in read(p):
            if name == '<class>': supers[cls] = calls.split(' ')[0]; continue
            c = set() if calls == '-' else set(calls.split(' '))
            exact[(cls, name, desc)] = (int(n), c); by_name[(cls, name)] |= c
        return exact, by_name, supers
    def closure(by_name, cls, calls, follow):
        """the calls of a body and of every method of a class `follow` accepts that it calls (by name), transitively"""
        seen = set(); todo = list(calls); out = set()
        while todo:
            c = todo.pop(); out.add(c)
            owner, _, m = c.rpartition('.')
            if (owner, m) in seen or not follow(owner): continue
            seen.add((owner, m)); todo += list(by_name.get((owner, m), ()))
        return out
    mb, mb_by_name, _ = read_bodies(main_bodies_f); ob, ob_by_name, o_super = read_bodies(overlay_bodies_f)
    listed_tests = {r[1].split('.')[-1] for r in read(differences_f) if not r[0].startswith('#') and len(r) > 1}
    def top(c): return c.split('$')[0]
    shadow_tops = {top(c) for c in overlay_classes}
    oc = json.load(open(overlay_census_f))
    named = {k.split('|')[0].replace('/', '.') for k, us in oc['refs'].items()
             if any(oc['jar_of'].get(u) in OVERLAY_JARS for u in us)}
    shared_tops = {top(c) for c in named} - shadow_tops
    for t in sorted({P + k for k in SHARED_WHY} ^ {P + k for k in SHARED_CALL}):
        sql_faults.append("SHARED_CALL does not name who called %s shared (or names a type SHARED_WHY lacks)" % t)
    for t in sorted(shared_tops ^ {P + k for k in SHARED_WHY}):
        sql_faults.append("the shared types are not SHARED_WHY's: %s (named by the overlay's jars and not shadowed: %s)"
                          % (t, t in shared_tops))
    SHARED = {r[0]: SHARED_WHY.get(top(r[0])[len(P):], '?') for r in main if top(r[0]) in shared_tops}
    # the twelve dialects' shadows: the overlay's classes that are SqlDialects (AnsiSqlRenderer's subclasses)
    def supers_of(c):
        while c in o_super: c = o_super[c]; yield c
    dialects = sorted(c for c in overlay_classes if P + 'AnsiSqlRenderer' in supers_of(c))
    def declarer(c, kind, name, desc, static):
        """the overlay's class that declares the member for the shadow c: itself, or one it extends"""
        for d in [c] + list(supers_of(c)):
            if (d, kind, name, desc, static) in overlay: return d
        return None
    def sql_door(cls, kind, name, desc, static):
        simple = cls.split('.')[-1]
        if kind == 'class': return 'the class'
        if kind == 'field':
            if (simple, name) not in FIELD_DOORS: sql_faults.append('no door named for the overlay constant %s.%s' % (simple, name))
            return FIELD_DOORS.get((simple, name), '?')
        d = declarer(cls, kind, name, desc, static)
        n, calls = ob[(d, name, desc)]
        is_mirror = lambda c: c.rpartition('.')[2].startswith(MIRROR)
        mirrored = sorted(c for c in calls if is_mirror(c))
        calls = closure(ob_by_name, d, [c for c in calls if not is_mirror(c)], lambda o: o in overlay_classes)
        if any(is_mirror(c) for c in calls): sql_faults.append('%s.%s reaches the mirror of main\'s logic past its own body' % (simple, name))
        mirror = ''
        if mirrored:
            reached = closure(ob_by_name, d, mirrored, lambda o: o == d)
            own = {m for (c, m, _), _ in ob.items() if c == d and (m.startswith(MIRROR) or m.startswith('lambda$' + MIRROR))}
            used = sorted(m for m in own if d + '.' + (m.split('$')[1] if m.startswith('lambda$') else m) in reached)
            asks = sorted(c[len(P):] for c in reached if c.startswith(P + 'SqlDialect.'))
            stray = sorted(c for c in reached if c.startswith(P + 'RustDialects.') or c.startswith('com.legend.ffi.'))
            if stray: sql_faults.append('the mirror of main\'s logic behind %s.%s calls the Rust library: %s' % (simple, name, ' '.join(stray)))
            mirror = ("; a dialect that is not the layer's own: the overlay's Java mirror of main's logic (%s: %d instructions), asking the given object (%s), no call of the Rust library"
                      % (' '.join(m for m in used if not m.startswith('lambda$')),
                         sum(k for (c, m, _), (k, _) in ob.items() if c == d and m in used), ', '.join(asks) or 'nothing'))
        rust = sorted({c[len(P):] for c in calls if c.startswith(P + 'RustDialects.') and not c.endswith('.provider')}
                      | {'the delegate ' + c[len(P):] for c in calls if c.startswith(P + 'SqlDialect.') and not c.endswith('.getClass')}
                      | {c[len('com.legend.'):] for c in calls if c.startswith('com.legend.ffi.')})
        inherited = '' if d == cls else '(inherited from the shadow %s) ' % d.split('.')[-1]
        if rust: return inherited + ', '.join(rust[:3]) + (' +%d' % (len(rust) - 3) if len(rust) > 3 else '') + RUST + mirror
        if mirror: sql_faults.append('%s.%s has the mirror of main\'s logic and no door to Rust' % (simple, name))
        return inherited + "the overlay's own Java (%d instructions): no call of the Rust library" % n
    def layer_calls(cls, name, desc):
        """what a body of main's calls of the layer outside its own nest, through its nest's own methods: by whose"""
        n, calls = mb[(cls, name, desc)]
        calls = closure(mb_by_name, cls, calls, lambda o: top(o) == top(cls))
        out = collections.defaultdict(set)
        for c in calls:
            owner, _, m = c.rpartition('.')
            if not owner.startswith(P) or top(owner) == top(cls) or m == 'getClass': continue
            out['shadow' if top(owner) in shadow_tops else 'shared' if owner in SHARED else 'mains'].add(owner[len(P):] + '.' + m)
        return n, out
    def is_default(cls, kind, name, desc, static):
        return cls == P + 'SqlDialect' and kind == 'method' and static == '-' and (cls, name, desc) in mb
    # what the mirror's own bytecode calls of SqlDialect (the given object): the overlay's CatalogModel's asMains* bodies
    mirror_calls = {c[len(P + 'SqlDialect.'):] for (c0, m0, _), (_, calls) in ob.items()
                    if c0 == P + 'CatalogModel' and (m0.startswith(MIRROR) or m0.startswith('lambda$' + MIRROR))
                    for c in calls if c.startswith(P + 'SqlDialect.')}
    for m in MIRROR_ASKS:
        if m not in mirror_calls: sql_faults.append("the mirror's listed exception names SqlDialect.%s, which the overlay's CatalogModel.%s* does not call (it calls: %s)" % (m, MIRROR, ' '.join(sorted(mirror_calls)) or 'nothing'))
    mirror_defaults = []
    def mirror_receivers(cls, name, desc, ran):
        """THE MIRROR'S LISTED EXCEPTION (MIRROR_ASKS): the receiver classes (simple names) of a default of SqlDialect
        that ran under the swap from the overlay's CatalogModel alone, each none of the twelve; None when it does not hold"""
        if name not in MIRROR_ASKS or name not in mirror_calls or ran != ['overlay']: return None
        if entered_full[(cls, name + desc)]['overlay'] != {P + 'CatalogModel'}: return None
        on = receivers[(cls, name + desc)]['overlay']
        # a receiver is `<class>@<its jar>`: none may be one of the twelve by name, nor ANY class of the overlay's jars
        # (the library's own dialect object, a shadow's nested class): the exception is for a dialect that is not the layer's
        ours = lambda r: r.partition('@')[0] in dialects or (r.partition('@')[2].startswith('core_rust/') and r.partition('@')[2].split('/')[1] in OVERLAY_JARS)
        if not on or any(ours(r) for r in on): return None
        return sorted({r.partition('@')[0].split('.')[-1] for r in on})
    def sql_shared(cls, kind, name, desc, static, l, e):
        if kind == 'class': return 'shared', SHARED[cls]
        if kind == 'field': return 'shared', "a constant of the shared type (no code)"
        declaring = [d for d in dialects if declarer(d, kind, name, desc, static)]
        answered = 'the %d dialect shadows answer it (%d declare it, MySql through MariaDb): Rust' % (len(dialects), len(declaring))
        if (cls, name, desc) not in mb:
            if cls == P + 'SqlDialect':
                if len(declaring) != len(dialects): sql_faults.append('SqlDialect.%s%s is abstract and %d of %d dialect shadows declare it' % (name, desc, len(declaring), len(dialects)))
                return 'shared', 'no logic: abstract; ' + answered
            return 'shared', 'no logic: abstract (an interface method; the implementing class answers)'
        n, calls = layer_calls(cls, name, desc)
        why = "main's Java, %d instructions" % n
        if calls['mains']: why += "; calls main's unshadowed " + ' '.join(sorted(calls['mains']))
        if calls['shadow']: why += '; calls the shadowed ' + ' '.join(sorted(calls['shadow'])) + ' (the overlay answers)'
        if is_default(cls, kind, name, desc, static):
            if len(declaring) != len(dialects):
                sql_faults.append("SqlDialect's default %s%s is not overridden by the dialect shadows %s" % (name, desc, ' '.join(sorted(set(dialects) - set(declaring)))))
            ran = [k for k in ('product', 'generator', 'overlay') if e.get(k)]
            on = mirror_receivers(cls, name, desc, ran)
            if on is not None:
                mirror_defaults.append(name)
                return 'shared', (MIRROR_DEFAULT + ": entered from the overlay's CatalogModel alone (its %s* methods, main's logic carried as Java for a dialect that is not the layer's own, asking the object it is given as main's class does), on objects of %d class%s that %s none of the %d dialect shadows and of no jar of the overlay's (%s); "
                                  % (MIRROR, len(on), '' if len(on) == 1 else 'es', 'is' if len(on) == 1 else 'are', len(dialects), ' '.join(on[:4]) + (' +%d' % (len(on) - 4) if len(on) > 4 else ''))
                                  + answered + "; main's body (%s) is entered from that and from tests" % why[len("main's Java, "):])
            if ran: sql_faults.append("SqlDialect's default %s%s ran under the swap, entered from %s" % (name, desc, summary(e)))
            return 'shared', 'a default, never run on the swapped path: ' + answered + "; main's body (%s) is entered from tests only or not at all" % why[len("main's Java, "):]
        if calls['mains']:
            # a shared type's member whose body runs main's unshadowed Java: it is not the hand-off's
            if any(l.get(k) or e.get(k) for k in ('product', 'generator', 'overlay')):
                sql_faults.append("%s#%s%s runs main's SQL Java (%s) and is reached from %s" % (cls, name, desc, ' '.join(sorted(calls['mains'])), summary(l) + ' / ' + summary(e)))
                return 'OPEN', why + ": reached from main's product code under the swap, no Rust twin"
            return 'out-of-scope', ('test-direct: ' if l.get('test') or e.get('test') else 'no-outside-caller: ') + why
        return 'shared', ('no logic beyond the carrier: ' if n <= CARRIER_INSTRUCTIONS and not calls['shadow'] else 'logic, answered by main\'s Java itself (a carrier\'s own; not SQL generation\'s passes): ') + why
    def sql_not_carried(cls, kind, name, desc, static, l, e):
        """a public member of a class the overlay shadows that the shadow does not have"""
        if cls == P + 'AnsiSqlRenderer' and kind == 'method' and static == '-' and (P + 'SqlDialect', kind, name, desc, static) in main_keys:
            # SqlDialect's own method, which main's renderer base implements and the overlay's leaves abstract
            declaring = [d for d in dialects if declarer(d, kind, name, desc, static)]
            if len(declaring) == len(dialects):
                return 'twin', "overlay AnsiSqlRenderer.%s: abstract in the overlay's base (SqlDialect's method); every one of the %d dialect shadows answers it: %s" % (
                    name, len(dialects), sql_door(dialects[0], kind, name, desc, static))
        if l.get('product') or l.get('generator') or e.get('product') or e.get('generator'):
            sql_faults.append("the shadow of %s lacks %s%s, which main's %s link" % (cls, name, desc, summary(l)))
            return 'OPEN', "the shadow does not carry it and main's product code links it: no Rust twin"
        tests = sorted(l.get('test', ()))
        if tests:
            unlisted = [t for t in tests if t not in listed_tests]
            if unlisted: sql_warnings.append('%s#%s%s: the shadow lacks it; linked by tests outside the list: %s' % (cls, name, desc, ' '.join(unlisted)))
            return 'out-of-scope', ("test-direct: the shadow does not carry it (no vacuous stub: the coordinator's call 2); linked by main's tests only"
                                    + (', every one a listed class of core_rust/swap/sql/SWAP_DIFFERENCES.tsv' if not unlisted else
                                       '; of them not in core_rust/swap/sql/SWAP_DIFFERENCES.tsv (they link it and do not fail on it): ' + ' '.join(unlisted)))
        return 'out-of-scope', "no-outside-caller: the shadow does not carry it; no class outside main's layer links it"

def referrer_kind(cls):
    jar = jar_of.get(cls, '?'); name = jar[:-4] if jar.endswith('.jar') else jar
    if cls.startswith('com/legend/generators/') and jar == 'libgenerators.jar': return 'generator'
    if name in testonly_names or (name.startswith('lib') and name[3:] in testonly_names): return 'test'
    if cls.startswith(PACKAGES):
        return 'overlay' if jar in LAYERS[LAYER]['shadows'] else 'layer'
    if jar in OVERLAY_JARS: return 'overlay'
    return 'product'

links = collections.defaultdict(lambda: collections.defaultdict(set))       # (class, name, desc) -> kind -> referrers
product_full = collections.defaultdict(set)   # (class, name, desc) or class -> main's product classes that link / enter it
ide_links = set()                             # (ide class, layer class, member, descriptor): the package's constant pools
class_links = collections.defaultdict(lambda: collections.defaultdict(set))  # class -> kind -> referrers
for key, users in census['refs'].items():
    owner, kind, name, desc = key.split('|')
    owner = owner.replace('/', '.'); name = name.strip('"')
    for u in users:
        if u.replace('/', '.').split('$')[0] == owner.split('$')[0]: continue
        k = referrer_kind(u); short = u.split('/')[-1].split('$')[0]
        class_links[owner][k].add(short)
        if kind != 'Class': links[(owner, name, desc)][k].add(short)
        if k == 'product':
            full = u.replace('/', '.')
            product_full[owner].add(full)
            if kind != 'Class': product_full[(owner, name, desc)].add(full)
            if full.startswith(IDE): ide_links.add((full, owner, name or '-', desc or '-'))

# who enters, under the swap (reach_report.py)
entered = collections.defaultdict(lambda: collections.defaultdict(set))      # (class, member) -> kind -> origins
entered_full = collections.defaultdict(lambda: collections.defaultdict(set))  # ... -> kind -> origins' full names
receivers = collections.defaultdict(lambda: collections.defaultdict(set))    # ... -> kind -> receiver classes (class@jar) of a default
cls_reach = {}
ide_enters = set()                            # (ide class, layer class, member+descriptor): direct entries, the reach run
product_origins = collections.defaultdict(set)   # class -> main's product classes it was loaded or entered from
for r in read(os.path.join(reach_dir, 'REACH_ORIGINS.tsv')):
    if r[0].startswith('#'): continue
    cls, event, kind, origin, jar, jvms, count, members = r[:8]
    if kind == 'product': product_origins[cls].add(origin)
    short = origin.split('.')[-1]
    # an origin with no code source (reach_report.py's LOADER: bytes a loader defined) is named with the class that
    # defined it -- the loader's top-level class: a nested or anonymous loader's number is not the table's to carry
    if jar.startswith('?loader:'): short += '(defined-by:%s)' % jar[len('?loader:'):].rpartition('@')[0].split('.')[-1].split('$')[0]
    if event == 'enter' and members != '-':
        for m in members.split(' '):
            entered[(cls, m)][kind].add(short)
            entered_full[(cls, m)][kind].add(origin)
        # the receivers of the default methods among them (reach_report.py's last column; absent in an older report)
        for mr in (r[10].split(' ') if len(r) > 10 and r[10] != '-' else ()):
            m, _, on = mr.partition('=')
            receivers[(cls, m)][kind].add(on)
            if kind == 'product':
                product_full[(cls, m)].add(origin)
                if origin.startswith(IDE): ide_enters.add((origin, cls, m))
for r in read(os.path.join(reach_dir, 'REACH_CLASSES.tsv')):
    if not r[0].startswith('#'): cls_reach[r[0]] = r
KINDS = ['test', 'product', 'generator', 'overlay', 'third-party']

def summary(d, order=('product', 'generator', 'overlay', 'test', 'layer')):
    return '; '.join('%s: %s' % (k, ' '.join(sorted(d[k])[:4]) + (' +%d' % (len(d[k]) - 4) if len(d[k]) > 4 else '')) for k in order if d.get(k)) or '-'

def door(cls, name, desc):
    simple = cls.split('.')[-1]
    if '$' in simple: return RECORD
    for (c, n), d in DOORS.items():
        if c == simple and (name + desc).startswith(n): return d
    return None

# members of a shared type whose bodies link a class of the layer that is not shared (javap over the 8 shared classes)
SHARED_BUT_MAINS = {
    ('com.legend.lexer.TokenStream', 'lexRange'):
        "its body calls main's Lexer.tokenizeRange; linked outside the layer by main's tests only (LexRangeTest, PlantedParse)",
}
rows = []; counts = collections.Counter(); faults = []
for cls, kind, name, desc, static in main:
    if kind == 'internal': continue
    l = links.get((cls, name, desc), {}) if kind != 'class' else class_links.get(cls, {})
    e = entered.get((cls, name + desc), {}) if kind in ('method', 'constructor') else {}
    outer = cls.split('$')[0]
    if (cls, kind, name, desc, static) in overlay or SQL and kind == 'method' and declarer(cls, kind, name, desc, static):
        d = sql_door(cls, kind, name, desc, static) if SQL else 'the class' if kind == 'class' else door(cls, name, desc)
        if d is None: faults.append('no Rust door named for the overlay member %s#%s%s' % (cls, name, desc)); d = '?'
        disp, why = 'twin', "overlay %s%s: %s" % (cls.split('.')[-1], '' if kind == 'class' else '.' + name, d)
    elif (cls, name) in SHARED_BUT_MAINS:
        # a shared type's member whose body calls into main's parser Java: it is not the hand-off's
        if any(l.get(k) or e.get(k) for k in ('product', 'generator', 'overlay')):
            faults.append("%s#%s runs main's parser Java and is reached from %s" % (cls, name, summary(l) + ' / ' + summary(e)))
        disp, why = 'out-of-scope', "test-direct: " + SHARED_BUT_MAINS[(cls, name)]
    elif cls in SHARED:
        disp, why = sql_shared(cls, kind, name, desc, static, l, e) if SQL else ('shared', SHARED[cls])
    elif l.get('product') or e.get('product'):
        who = (product_full.get((cls, name, desc), set()) if kind != 'class' else product_full.get(cls, set())) \
            | product_full.get((cls, name + desc), set())
        other = sorted(w for w in who if not w.startswith(IDE))
        if other or not who:
            faults.append("%s#%s%s is reached from main's product code outside com.legend.ide (%s) and has no Rust twin"
                          % (cls, name, desc, ' '.join(other) or '?'))
            disp, why = 'OPEN', "main's product code reaches it under the swap: no Rust twin"
        else:
            disp, why = 'out-of-scope', IDE_WHY
    elif SQL and (cls in overlay_classes or outer in overlay_classes):
        disp, why = sql_not_carried(cls, kind, name, desc, static, l, e)
    elif cls in overlay_classes or outer in overlay_classes:
        if l.get('test') or l.get('generator'):
            faults.append("the shadow of %s lacks %s%s, which main's %s link" % (cls, name, desc, summary(l)))
        disp, why = 'out-of-scope', "no-outside-caller: the shadow does not carry it; no class outside main's layer links it"
    elif l.get('generator') or e.get('generator'):
        disp, why = 'out-of-scope', "generator: linked outside the layer by spec's PreludeGenerator (a build action) and tests only"
    elif l.get('test') or e.get('test'):
        disp, why = 'out-of-scope', "test-direct: linked outside the layer by main's tests only (they test main's Java itself)"
    else:
        disp, why = 'out-of-scope', "no-outside-caller: no class outside main's layer links it"
    counts[(kind, disp, why.split(':')[0] if disp == 'out-of-scope' or SQL and disp == 'shared' and kind != 'class' else '')] += 1
    rows.append([cls, kind, name, desc, static, disp, why, summary(l), summary(e, ('product', 'generator', 'overlay', 'test'))])
os.makedirs(out_dir, exist_ok=True)
with open(os.path.join(out_dir, T + '_ENTRY_POINTS.tsv'), 'w') as o:
    o.write('# class\tkind\tname\tdescriptor\tstatic\tdisposition\tthe twin, or the reason\tlinked from outside the layer by (constant-pool census)\tentered directly under the swap from (reach run; methods only)\n')
    for r in rows: o.write('\t'.join(r) + '\n')

# THE REACH TABLE: every class of the layer
with open(os.path.join(out_dir, T + '_REACH.tsv'), 'w') as o:
    o.write('# class\tpublic\tdisposition\tJVMs that loaded it\tJVMs that entered it\t' + '\t'.join('entries from %s (JVMs)' % k for k in KINDS) + '\tlinked from outside the layer by' + ('\tloads, by origin kind\tnote' if SQL else '') + '\n')
    rc = collections.Counter(); reach_of = {}
    for cls, kind, name, desc, static in main:
        if kind not in ('class', 'internal'): continue
        r = cls_reach.get(cls)
        ent = {k: r[3 + i] for i, k in enumerate(KINDS)} if r else {k: '0 (0)' for k in KINDS}
        loads = {k: int(r[3 + len(KINDS) + i]) for i, k in enumerate(KINDS)} if r else {k: 0 for k in KINDS}
        has = lambda k: not ent[k].startswith('0 ') or loads[k] > 0
        note = []
        if SQL:
            who, text = NOTES.get(cls, (None, '-'))
            if who and r is not None and who not in ' '.join(o2 for (c2, m2), ks in entered.items() if c2 == cls for o2 in ks.get('test', ())):
                sql_warnings.append("the note of %s names %s, which did not enter it in this reach run" % (cls, who))
            note = ['; '.join('%s %d' % (k, loads[k]) for k in KINDS if loads[k]) or '-', text]
        if cls in overlay_classes: disp = 'shadow'                       # main's class of this name is never loaded
        elif cls in SHARED: disp = 'shared'
        elif r is None: disp = 'not-loaded'
        elif has('product'):                                              # entered, or loaded, from main's product code
            other = sorted(w for w in product_origins.get(cls, set()) if not w.startswith(IDE))
            if other or not product_origins.get(cls):
                faults.append("%s is reached under the swap from main's product code outside com.legend.ide: %s" % (cls, ' '.join(other) or '?'))
                disp = 'PRODUCT'
            else: disp = IDE_REACH                                        # from com.legend.ide alone: listed, the server stage's
        elif SQL and ent['generator'].startswith('0 '):   # sql goes by ENTRIES: a class a build action only loads is loaded-only
            disp = 'test-direct' if not ent['test'].startswith('0 ') else 'overlay' if not ent['overlay'].startswith('0 ') else 'loaded-only'
        elif has('generator'): disp = 'generator'
        elif not ent['test'].startswith('0 '): disp = 'test-direct'
        elif has('overlay') and not (SQL and ent['overlay'].startswith('0 ')): disp = 'overlay'
        else: disp = 'loaded-only'                                        # a test's class scan or link; never entered
        if disp == 'shadow' and r is not None: faults.append("main's %s was loaded under the swap although the overlay shadows it" % cls)
        if disp == 'overlay': faults.append('%s is entered from the overlay but is not in SHARED' % cls)
        rc[disp] += 1; reach_of[cls] = disp
        o.write('\t'.join([cls, 'public' if kind == 'class' else 'internal', disp, r[1] if r else '0', r[2] if r else '0'] + [ent[k] for k in KINDS] + [summary(class_links.get(cls, {}))] + note) + '\n')

# THE IDE LIST: `link` = a constant-pool reference of a com.legend.ide class to a class of the layer that is neither a
# shadow nor shared (member `-` = the class itself: a type test, a cast, a field's owner); `enter` = a method of the
# layer entered directly from a com.legend.ide class under the swap (the reach run; shared types included, so the
# package's every caller is named). ParserEntryPointsTest holds the `link` rows exact (class files), the reach guard
# the `enter` rows (the agent).
with open(os.path.join(out_dir, 'SQL_SHARED_REACH.tsv' if SQL else 'PARSER_IDE_REACH.tsv'), 'w') as o:
  if SQL:
    # WHAT RUNS OF MAIN'S LAYER ON THE SWAPPED PATH: every method of a shared type entered directly, under the swap,
    # from an origin that is not a test -- main's product code, a build action, the overlay itself -- with its body
    ide_rows = []; shared_lines = []; logic = collections.Counter()
    for (cls, m), ks in sorted(entered.items()):
        if cls not in SHARED or not any(ks.get(k) for k in ('product', 'generator', 'overlay')): continue
        name, desc = m[:m.index('(')], m[m.index('('):]
        n, calls = layer_calls(cls, name, desc) if (cls, name, desc) in mb else (0, {})
        if calls.get('mains'): sql_faults.append("%s#%s runs main's unshadowed %s under the swap, entered from %s" % (cls, m, ' '.join(sorted(calls['mains'])), summary(ks)))
        ide_rows.append((cls, 'enter', name, desc))
        # LOGIC ENTERED FROM PRODUCT CODE: a body past the carrier's line that main's product code enters directly
        is_logic = n > CARRIER_INSTRUCTIONS and bool(ks.get('product'))
        if is_logic: logic[top(cls)[len(P):]] += 1
        shared_lines.append('\t'.join([cls, name, desc, str(n), (' '.join(sorted(calls.get('mains', ()))) or '-') + ' | ' + (' '.join(sorted(calls.get('shadow', ()))) or '-'),
                                       summary(ks, ('product', 'generator', 'overlay')), 'logic-from-product' if is_logic else '-']) + '\n')
    o.write("# THE SHARED TYPES ON THE SWAPPED PATH: every method of a shared class of main's SQL layer entered directly under the swap from an origin that is not a test (the reach run), with what its body is (class files)\n")
    o.write("# THE LIST (bar item 5, met with list): the shared types -- the classes of main's layer the overlay's jars name and do not shadow -- each with who called it shared and the reason (docs/rust-port/SQL_ENTRY_POINTS.md, table C)\n")
    for k in sorted(SHARED_WHY):
        o.write('# shared\t%s\t%s\t%s\n' % (P + k, SHARED_CALL.get(k, '-'), SHARED_WHY[k]))
    o.write("# LOGIC ENTERED FROM PRODUCT CODE (the last column's `logic-from-product`): a method of more than %d instructions entered directly from main's product code: %d (%s). Columns four and five are of the method's own body and its own nest: its calls of other shared types (SqlDialect's methods, which the shadows answer) are not listed\n"
            % (CARRIER_INSTRUCTIONS, sum(logic.values()), ', '.join('%s %d' % (k, logic[k]) for k in sorted(logic)) or 'none'))
    o.write('# class\tmember\tdescriptor\tinstructions\tcalls of the layer outside its own class (main\'s unshadowed | the shadowed)\tentered from\tlogic entered from product code\n')
    for line in shared_lines: o.write(line)
    faults += sql_faults
  else:
    o.write('# OUT OF SCOPE: IDE, SERVER STAGE (ruling 64; the coordinator, 2026-12-22). What main\'s com.legend.ide links and enters of main\'s parser layer under the swap: exact, guarded both ways\n')
    o.write('# com.legend.ide class\thow\tclass of the layer\tmember\tdescriptor\tthe class\'s reach (PARSER_REACH.tsv)\n')
    ide_rows = []
    for who, owner, name, desc in ide_links:
        if reach_of.get(owner) not in ('shared', 'shadow'): ide_rows.append((who, 'link', owner, name, desc, reach_of.get(owner, '?')))
    for who, cls, m in ide_enters:
        ide_rows.append((who, 'enter', cls, m[:m.index('(')], m[m.index('('):], reach_of.get(cls, '?')))
    for r in sorted(ide_rows):
        if r[5] not in (IDE_REACH, 'shared'): faults.append('com.legend.ide reaches %s, whose reach is %s' % (r[2], r[5]))
        o.write('\t'.join(r) + '\n')
if SQL:
    print("methods of shared types entered under the swap from an origin that is not a test:", len(ide_rows))
    print("of them logic entered from product code (more than %d instructions):" % CARRIER_INSTRUCTIONS, sum(logic.values()), dict(logic))
    print("defaults of SqlDialect run under the swap by the mirror alone (the listed exception, %s):" % ' '.join(MIRROR_ASKS), len(mirror_defaults), ' '.join(sorted(mirror_defaults)))
    for w in sql_warnings: print('NOTE', w)
else:
    print('the ide list:', collections.Counter(r[1] for r in ide_rows), 'callers', sorted({r[0] for r in ide_rows}))
members = sum(v for (k, d, w), v in counts.items() if k != 'class')
print('public classes:', sum(v for (k, d, w), v in counts.items() if k == 'class'), '; public members:', members)
for key in sorted(counts): print('  %-12s %-13s %-18s %d' % (key + (counts[key],)))
by = collections.Counter()
for (k, d, w), v in counts.items():
    if k != 'class': by[(d, w)] += v
print('members by disposition:', dict(by))
print('classes by reach:', dict(rc))
for f in faults: print('FAULT', f)
sys.exit(1 if faults else 0)
