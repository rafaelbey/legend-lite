#!/usr/bin/env python3
"""entry_points.py MAIN.members OVERLAY.members CENSUS.json TESTONLY.txt REACH_DIR OUT_DIR: writes the parser gate's
three tables (bar item 5; docs/rust-port/PARSER_ENTRY_POINTS.md says what they mean and how each input is made):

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

main_f, overlay_f, census_f, testonly_f, reach_dir, out_dir = sys.argv[1:7]

# THE HAND-OFF'S OWN TYPES (kind iv): classes of main's layer the overlay itself names -- loaded from MAIN'S jar under
# the swap by design, each measured as reached from an overlay class (REACH_ORIGINS' kind `overlay`), plus the records
# and constants that travel inside them. Exact: the guard allows these and no other.
SHARED = {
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
DOORS = {
    ('PmcdParser', 'parse'): 'RustParsers.model -> lite-ffi `model` -> lite_front::doors::pmcd',
    ('PmcdParser', 'parseModel'): 'RustParsers.model -> lite-ffi `model` -> lite_front::doors::pmcd (engine level)',
    ('PmcdParser', 'parseDocument'): 'RustParsers.document -> lite-ffi `document` -> lite_front::doors::document_with_overlays',
    ('PmcdParser', 'parseSections'): 'RustParsers.sections -> lite-ffi `sections` -> lite_front::probes::sections',
    ('PmcdParser', 'requireCleanHeader'): "the overlay's own check over TokenStream.SectionHeader (no parsing; main's words)",
    ('SpecParser', 'parse(Ljava/lang/String;'): 'RustParsers.spec -> lite-ffi `spec` -> lite_front::doors::spec',
    ('SpecParser', 'parse(Lcom/legend/lexer/TokenStream;'): 'RustParsers.tokenEntry -> lite-ffi `tokenSpec` -> lite_front::probes::token_entry',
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
IDE = 'com.legend.ide.'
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

def referrer_kind(cls):
    jar = jar_of.get(cls, '?'); name = jar[:-4] if jar.endswith('.jar') else jar
    if cls.startswith('com/legend/generators/') and jar == 'libgenerators.jar': return 'generator'
    if name in testonly_names or (name.startswith('lib') and name[3:] in testonly_names): return 'test'
    if cls.startswith('com/legend/parser/') or cls.startswith('com/legend/lexer/'):
        return 'overlay' if jar in ('libparser_doors.jar', 'librust_parser.jar') else 'layer'
    if jar in ('libffi.jar', 'librust_parser.jar', 'libparser_doors.jar', 'libparser_token_probe_doors.jar'): return 'overlay'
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
cls_reach = {}
ide_enters = set()                            # (ide class, layer class, member+descriptor): direct entries, the reach run
product_origins = collections.defaultdict(set)   # class -> main's product classes it was loaded or entered from
for r in read(os.path.join(reach_dir, 'REACH_ORIGINS.tsv')):
    if r[0].startswith('#'): continue
    cls, event, kind, origin, jar, jvms, count, members = r[:8]
    if kind == 'product': product_origins[cls].add(origin)
    if event == 'enter' and members != '-':
        for m in members.split(' '):
            entered[(cls, m)][kind].add(origin.split('.')[-1])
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
    if (cls, kind, name, desc, static) in overlay:
        d = 'the class' if kind == 'class' else door(cls, name, desc)
        if d is None: faults.append('no Rust door named for the overlay member %s#%s%s' % (cls, name, desc)); d = '?'
        disp, why = 'twin', "overlay %s%s: %s" % (cls.split('.')[-1], '' if kind == 'class' else '.' + name, d)
    elif (cls, name) in SHARED_BUT_MAINS:
        # a shared type's member whose body calls into main's parser Java: it is not the hand-off's
        if any(l.get(k) or e.get(k) for k in ('product', 'generator', 'overlay')):
            faults.append("%s#%s runs main's parser Java and is reached from %s" % (cls, name, summary(l) + ' / ' + summary(e)))
        disp, why = 'out-of-scope', "test-direct: " + SHARED_BUT_MAINS[(cls, name)]
    elif cls in SHARED:
        disp, why = 'shared', SHARED[cls]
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
    counts[(kind, disp, why.split(':')[0] if disp == 'out-of-scope' else '')] += 1
    rows.append([cls, kind, name, desc, static, disp, why, summary(l), summary(e, ('product', 'generator', 'overlay', 'test'))])
os.makedirs(out_dir, exist_ok=True)
with open(os.path.join(out_dir, 'PARSER_ENTRY_POINTS.tsv'), 'w') as o:
    o.write('# class\tkind\tname\tdescriptor\tstatic\tdisposition\tthe twin, or the reason\tlinked from outside the layer by (constant-pool census)\tentered directly under the swap from (reach run; methods only)\n')
    for r in rows: o.write('\t'.join(r) + '\n')

# THE REACH TABLE: every class of the layer
with open(os.path.join(out_dir, 'PARSER_REACH.tsv'), 'w') as o:
    o.write('# class\tpublic\tdisposition\tJVMs that loaded it\tJVMs that entered it\t' + '\t'.join('entries from %s (JVMs)' % k for k in KINDS) + '\tlinked from outside the layer by\n')
    rc = collections.Counter(); reach_of = {}
    for cls, kind, name, desc, static in main:
        if kind not in ('class', 'internal'): continue
        r = cls_reach.get(cls)
        ent = {k: r[3 + i] for i, k in enumerate(KINDS)} if r else {k: '0 (0)' for k in KINDS}
        loads = {k: int(r[3 + len(KINDS) + i]) for i, k in enumerate(KINDS)} if r else {k: 0 for k in KINDS}
        has = lambda k: not ent[k].startswith('0 ') or loads[k] > 0
        if cls in overlay_classes: disp = 'shadow'                       # main's class of this name is never loaded
        elif cls in SHARED: disp = 'shared'
        elif r is None: disp = 'not-loaded'
        elif has('product'):                                              # entered, or loaded, from main's product code
            other = sorted(w for w in product_origins.get(cls, set()) if not w.startswith(IDE))
            if other or not product_origins.get(cls):
                faults.append("%s is reached under the swap from main's product code outside com.legend.ide: %s" % (cls, ' '.join(other) or '?'))
                disp = 'PRODUCT'
            else: disp = IDE_REACH                                        # from com.legend.ide alone: listed, the server stage's
        elif has('generator'): disp = 'generator'
        elif not ent['test'].startswith('0 '): disp = 'test-direct'
        elif has('overlay'): disp = 'overlay'
        else: disp = 'loaded-only'                                        # a test's class scan or link; never entered
        if disp == 'shadow' and r is not None: faults.append("main's %s was loaded under the swap although the overlay shadows it" % cls)
        if disp == 'overlay': faults.append('%s is entered from the overlay but is not in SHARED' % cls)
        rc[disp] += 1; reach_of[cls] = disp
        o.write('\t'.join([cls, 'public' if kind == 'class' else 'internal', disp, r[1] if r else '0', r[2] if r else '0'] + [ent[k] for k in KINDS] + [summary(class_links.get(cls, {}))]) + '\n')

# THE IDE LIST: `link` = a constant-pool reference of a com.legend.ide class to a class of the layer that is neither a
# shadow nor shared (member `-` = the class itself: a type test, a cast, a field's owner); `enter` = a method of the
# layer entered directly from a com.legend.ide class under the swap (the reach run; shared types included, so the
# package's every caller is named). ParserEntryPointsTest holds the `link` rows exact (class files), the reach guard
# the `enter` rows (the agent).
with open(os.path.join(out_dir, 'PARSER_IDE_REACH.tsv'), 'w') as o:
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
