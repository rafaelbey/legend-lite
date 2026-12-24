#!/usr/bin/env python3
"""layer_census.py [LAYER] EXECROOT JARS.rel OUT.json: constant-pool references of main's first-party jars (product AND
test, taken by cquery or from a run's build events -- never `ls bazel-bin`: turbine's header jars and stale jars are
there) to the classes of a layer of main's (layers.py: the parser's com.legend.parser.**, com.legend.lexer.** when
none is named; `sql` = com.legend.sql.dialect): for each (owner class, kind, member name, descriptor) the referring
classes with their jar. A header jar (-hjar, -tjar, -ijar) in the list is skipped. After stageO/o3/census.py."""
import subprocess, sys, re, zipfile, collections, json, os
from layers import LAYERS, layer_arg
layer = layer_arg(sys.argv); PACKAGES = LAYERS[layer]['packages']
er, rel, out = sys.argv[1:4]
jars = [os.path.join(er, l.strip()) for l in open(rel) if l.strip()
        and not re.search(r'-(hjar|tjar|ijar|native-header)\.jar$', l.strip())]
LAYER = tuple(p.encode() for p in PACKAGES)
pat = re.compile(r'= (Methodref|InterfaceMethodref|Fieldref)\s+\S+\s+//\s+"?(\S+?)"?\.(\S+?):(\S+)')
cls = re.compile(r'= Class\s+\S+\s+//\s+"?\[*L?((?:%s)[\w/$]+);?"?' % '|'.join(re.escape(p) for p in PACKAGES))
refs = collections.defaultdict(set); seen = {}; scanned = 0
for j in jars:
    try: z = zipfile.ZipFile(j)
    except Exception: continue
    names = [n[:-6] for n in z.namelist() if n.endswith('.class') and n.startswith('com/legend/')]
    names = [n for n in names if n not in seen]
    for n in names: seen[n] = os.path.basename(j)
    todo = [n for n in names if any(s in z.read(n + '.class') for s in LAYER)]
    scanned += len(names)
    for i in range(0, len(todo), 60):
        chunk = todo[i:i + 60]
        o = subprocess.run(['javap', '-v', '-p', '-cp', j] + [c.replace('/', '.') for c in chunk], capture_output=True, text=True).stdout
        cur = None
        for line in o.split('\n'):
            if line.startswith('Classfile '): cur = None; continue
            if cur is None:
                m = re.match(r'^(?:public |final |abstract |static |private |protected |synchronized |strictfp |sealed |non-sealed )*(?:class|interface|enum|record|@interface) ([\w.$]+)', line)
                if m: cur = m.group(1).replace('.', '/')
                continue
            p = pat.search(line)
            if p and p.group(2).startswith(PACKAGES):
                refs[(p.group(2), p.group(1), p.group(3), p.group(4))].add(cur)
            c = cls.search(line)
            if c: refs[(c.group(1), 'Class', '', '')].add(cur)
json.dump({'refs': {'|'.join(k): sorted(v) for k, v in refs.items()}, 'jar_of': seen}, open(out, 'w'), indent=0)
print(len(refs), 'distinct members/classes of the layer referenced; classes scanned', scanned, 'jars', len(jars))
