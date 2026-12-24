#!/usr/bin/env python3
"""reach_report.py [LAYER] TESTONLY.txt OUT_DIR REPORT_DIR[=java_run]... : sums the reports the reach agent wrote
(//core_rust:reach_agent_deploy.jar, com.legend.corerust.reach; one reach-<pid>-<nanos>.tsv per JVM) over a run of
main's suite under --//core_rust:swap=//core_rust:LAYER (layers.py; the parser when none is named). A report holds
every layer's rows: the layer's are taken by the classes' packages.

TESTONLY.txt: the labels `bazel query 'attr(testonly, 1, //...)'` prints (a jar's target is test code when it is one
of them). A REPORT_DIR given as DIR=java_run holds the reports of build actions (java_run), any other the test JVMs'.

Each JVM is SWAPPED when its class path's first PmcdParser (sql: AnsiSqlRenderer) is the overlay's (the report's `# first` lines), else NOT
SWAPPED (main's Java parser answers there by construction: the flag does not reach it) and kept apart.
An event's KIND, by its ORIGIN (the nearest caller that is neither the layer nor the JDK):
  overlay     a class of the overlay's jars (core_rust/...): the hand-off reading main's types
  generator   any origin in a java_run JVM (a build action)
  test        a class of a testonly target's jar, or JUnit itself
  third-party a class of a Maven jar (a jar under a version directory: ArchUnit reading main's classes by reflection);
              loads only, attributed to the JVM's test (--select-class)
  product     any other class: main's product code reaching main's parser layer under the swap
An entry is a METHOD's (a static field read -- an enum's constant, TokenStreamCursor.IDENTIFIER_TOKENS -- is not seen;
the class's load is).
Writes OUT_DIR/REACH_ORIGINS.tsv (swapped JVMs: class, event, kind, origin, its jar, JVMs, count, members entered
directly, a first stack), OUT_DIR/REACH_CLASSES.tsv (per class: JVMs that loaded it, entered or only loaded, counts
per kind), OUT_DIR/REACH_NOT_SWAPPED.tsv (the JVMs kept apart, by command) and prints the totals."""
import sys, os, glob, collections, re
from layers import LAYERS, layer_arg, in_layer

layer = layer_arg(sys.argv); OVERLAY = LAYERS[layer]['overlay']; SENTINEL = LAYERS[layer]['sentinel']
testonly_file, out_dir = sys.argv[1:3]
dirs = sys.argv[3:]
testonly = set(l.strip() for l in open(testonly_file) if l.startswith('//'))

def jar_target(jar):
    # pkg/libNAME.jar -> //pkg:NAME (a library); pkg/NAME.jar -> //pkg:NAME (a test's or a binary's own jar)
    pkg, _, base = jar.rpartition('/')
    name = base[:-4] if base.endswith('.jar') else base
    return ['//%s:%s' % (pkg, name[3:] if name.startswith('lib') else name), '//%s:%s' % (pkg, name)]

full_path = {}  # the agent writes <dir>/<jar>: the package's last directory only; resolve by the labels we know
def is_test_jar(jar):
    pkg, _, base = jar.rpartition('/')
    name = base[:-4]
    names = {name, name[3:] if name.startswith('lib') else name}
    for label in testonly:
        p, _, n = label[2:].rpartition(':')
        if n in names and (p == pkg or p.endswith('/' + pkg)):
            return True
    return False

def kind_of(origin, jar, java_run):
    if jar.startswith('core_rust/') and jar.split('/')[1] in OVERLAY:
        return 'overlay'
    if java_run:
        return 'generator'
    if re.match(r'\d', jar):
        return 'third-party'
    if origin.startswith('org.junit.') or origin == 'java.lang.Thread' or is_test_jar(jar):
        return 'test'
    return 'product'

origins = collections.defaultdict(lambda: {'jvms': set(), 'count': 0, 'members': set(), 'stack': '', 'tags': set()})
classes = collections.defaultdict(lambda: {'load': set(), 'enter': set(), 'kinds': collections.Counter(), 'kjvms': collections.defaultdict(set)})
not_swapped = collections.Counter(); ns_classes = collections.defaultdict(set)
n = collections.Counter(); failures = []
for d in dirs:
    java_run = d.endswith('=java_run'); d = d.split('=')[0]
    for p in sorted(glob.glob(d + '/reach-*.tsv')):
        command = '?'; first = {}; rows = []
        for line in open(p, encoding='utf-8', errors='replace'):
            f = line.rstrip('\n').split('\t')
            if f[0] == '# command': command = f[1]
            elif f[0] == '# first': first[f[1]] = f[2]
            elif f[0] == '# FAILED': failures.append((p, f[1]))
            elif not f[0].startswith('#') and len(f) >= 8 and in_layer(layer, f[1]): rows.append(f)
        where = 'java_run' if java_run else 'test'
        n['JVMs ' + where] += 1
        if not rows:
            n['JVMs %s with no layer class' % where] += 1
            continue
        swapped = first.get(SENTINEL, '').startswith('core_rust/')
        main = command.split(' ')[0]
        sel = re.search(r'--select-class=(\S+)', command)
        tag = main if java_run or not sel else sel.group(1)
        if not swapped:
            n['JVMs %s NOT swapped with layer classes' % where] += 1
            not_swapped[(where, main, first.get(SENTINEL, '?'))] += 1
            for f in rows: ns_classes[(where, main)].add(f[1])
            continue
        n['JVMs %s swapped with layer classes' % where] += 1
        for event, cls, member, direct, origin, jar, count, stack in rows:
            k = kind_of(origin, jar, java_run)
            o = origins[(cls, event, k, origin, jar)]
            o['jvms'].add(p); o['count'] += int(count); o['tags'].add(tag)
            if event == 'enter' and direct == 'direct': o['members'].add(member)
            if not o['stack']: o['stack'] = stack
            c = classes[cls]; c[event].add(p); c['kinds'][(event, k)] += int(count); c['kjvms'][(event, k)].add(p)
os.makedirs(out_dir, exist_ok=True)
with open(os.path.join(out_dir, 'REACH_ORIGINS.tsv'), 'w') as o:
    o.write('# class\tevent\tkind\torigin\torigin jar\tJVMs\tcount\tmethods entered directly from the origin\tfirst stack (origin first)\tthe JVMs: a test JVM by its first --select-class, an action by its main class (up to 6)\n')
    for (cls, event, k, origin, jar), v in sorted(origins.items()):
        o.write('\t'.join([cls, event, k, origin, jar, str(len(v['jvms'])), str(v['count']), ' '.join(sorted(v['members'])) or '-', v['stack'], ' '.join(sorted(v['tags'])[:6])]) + '\n')
KINDS = ['test', 'product', 'generator', 'overlay', 'third-party']
with open(os.path.join(out_dir, 'REACH_CLASSES.tsv'), 'w') as o:
    o.write('# class\tJVMs that loaded it\tJVMs that entered it\t' + '\t'.join('%s: entries (JVMs)' % k for k in KINDS) + '\t' + '\t'.join('%s: loads' % k for k in KINDS) + '\n')
    for cls in sorted(classes):
        c = classes[cls]
        o.write('\t'.join([cls, str(len(c['load'])), str(len(c['enter']))]
                          + ['%d (%d)' % (c['kinds'][('enter', k)], len(c['kjvms'][('enter', k)])) for k in KINDS]
                          + [str(c['kinds'][('load', k)]) for k in KINDS]) + '\n')
with open(os.path.join(out_dir, 'REACH_NOT_SWAPPED.tsv'), 'w') as o:
    o.write('# where\tmain class\tfirst %s on the class path\tJVMs\tlayer classes loaded\n' % SENTINEL)
    for (where, main, first), c in sorted(not_swapped.items()):
        o.write('\t'.join([where, main, first, str(c), str(len(ns_classes[(where, main)]))]) + '\n')
for k in sorted(n): print(k, n[k])
print('layer classes loaded in swapped JVMs:', len(classes), '; top-level:', len({c.split('$')[0] for c in classes}))
print('entered:', sum(1 for c in classes.values() if c['enter']), '; loaded only:', sum(1 for c in classes.values() if not c['enter']))
for k in KINDS:
    print('kind %-9s classes entered: %d, classes loaded: %d' % (k, sum(1 for c in classes.values() if c['kinds'][('enter', k)]), sum(1 for c in classes.values() if c['kinds'][('load', k)])))
print('agent failures:', len(failures))
for f in failures[:10]: print('  FAILED', f)
