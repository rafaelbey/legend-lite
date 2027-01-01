# SCRATCH: Part 1's table from the no-swap accounting (spk build: JVM fine timers, Chromium coarse), each step's mark
import glob,statistics,re
import os
B=os.path.join(os.path.dirname(os.path.abspath(__file__)),'results')+'/'
def load(pat):
    runs={}
    for f in sorted(glob.glob(B+pat)):
        txt=open(f).read().replace('crossOriginIsolated=true | ','')
        for line in txt.splitlines():
            m=re.match(r'^(\d+)\t([\d.]+)\t(.*)$',line)
            if m: runs.setdefault(int(m.group(1)),[]).append(float(m.group(2)))
    return {k:statistics.median(v) for k,v in runs.items()}
J=load('p2-jvm-noswap-*.txt'); C=load('p2-chrome-noswap-*.txt')
JS=load('p2-jvm-swap-*.txt'); CS=load('p2-chrome-swap-*.txt')
def j(i): return J.get(i,0.0)
def c(i): return C.get(i,float('nan'))
rows=[
 # (label, jvm, chrome, mark, reason)
 ('name resolution: declarations', j(2)-j(60), None, 'R', "rewrites every declaration's names to full names, copying the records; binding stores ids instead"),
 ('name resolution: bodies', j(60), None, 'K', "qualifies the names in 901 classes' and 44 functions' bodies; moves into typing, which on compile types every body"),
 ('name resolution, whole (Chromium)', None, c(2), '', ''),
 ('adopt association qualified properties', j(4), c(4), 'K', 'model semantics (tiny)'),
 ('the index (ModelBuilder.from)', j(5), c(5), 'R', "names to records in string-keyed maps; the binder's declare pass replaces it"),
 ('E: store views lifted (LiftedViews)', j(7), c(7), 'K', 'each view lifted into a function: synthesis'),
 ('E: stores resolved (resolveAllStores)', j(9), c(9), 'S', "each mapping's store include closure"),
 ('E pre: include surface', j(10), c(10), 'S', "a mapping's included sets merged by name"),
 ('E pre: M2M cycles, declared keys', j(11), c(11), 'K', "cycle check, each set's own key text kept"),
 ('E pre: the record (ResolvedMapping, closure)', j(12), c(12), 'K', 'the record the expansion reads: sets by id, the closure'),
 ('E pre: extends flattened', j(13), c(13), 'K', "parent sets' property mappings merged into each child: records the expansion needs"),
 ('E pre: implicit inheritance', j(14), c(14), 'K', 'sets implied for subclasses: model semantics'),
 ('E pre: store references qualified', j(15), c(15), 'R', 'store names resolved by import scope'),
 ('E pre: implicit operations (routed targets)', j(16), c(16), 'R', 'a copy of the set map and lookups by name per mapping; adds an operation rarely'),
 ("E val: the sets' checks (property names, shapes)", j(18), c(18), 'R', "each mapped property found by name (lookups), shape rules (comparisons)"),
 ('E val: mapping-level checks', j(17)-j(18), c(17)-c(18), 'S', 'roots, duplicate ids, enumeration mappings'),
 ('E rec: expansion view (association ends injected)', j(19), c(19), 'K', 'synthesizes the join property mappings the expansion writes; kept on the record'),
 ('E rec: mapped classes of the closure', j(20), c(20), 'S', 'a set of class names'),
 ('E rec: checkSet', j(21), c(21), 'S', 'main table, joins, filters by name; structure rules walked per set'),
 ('E rec: checkAssociation', j(22), c(22), 'S', 'association mappings by name'),
 ('E rec: checkColumns', j(23), c(23), 'R', 'each column a mapping reads, found through views, database, table, by name'),
 ('E rec: findings onto the record', j(24), c(24), 'K', 'small'),
 ('E: after the pre-pass', j(25), c(25), 'K', 'expansions made waiting'),
 ('E: lifts (derived properties, constraints, defaults)', j(27), c(27), 'K', 'synthesis of functions'),
 ("E: the views' functions' names resolved (E.6)", j(28), c(28), 'K', 'name resolution of synthesized bodies: moves into typing'),
 ('E: assembly', j(29)+j(8), c(29)+c(8), 'K', 'small'),
 ('layer: before and after (adoption, merge)', j(56)+j(30), c(56)+c(30), 'K', 'platform adoption, layer merge'),
 ("the E-to-F gate: E's products and the boot layer indexed", j(31), c(31), 'S', "78 boot elements and E's products indexed by name; bound, ids for the batch"),
 ('F: classes: annotations', j(34), None, 'R', 'profile names looked up per class and property'),
 ('F: classes: supertypes', j(35), None, 'S', 'classify and kind'),
 ('F: classes: properties', j(36), None, 'K', "each property's type classified into a Type (built per property), duplicates, arity, bounds"),
 ('F: classes: derived properties', j(37), None, 'K', 'types classified, realizing function exists'),
 ('F: classes: constraints', j(38), None, 'S', 'realizing function exists, returns Boolean[1]'),
 ('F: classes, whole (Chromium)', None, c(58), '', ''),
 ('F: inheritance acyclic', j(39), c(39), 'S', 'walk of supers'),
 ('F: functions (signatures classified)', j(40), c(40), 'K', "each function's parameter and return types classified"),
 ("F: waiting mappings' classes classified", j(41), c(41), 'S', 'small'),
 ('F: duplicate signatures', j(42), c(42), 'S', "each function's id spelled and compared"),
 ('F: associations', j(43), c(43), 'S', 'ends classified, annotations'),
 ('F: graph edges', j(44), c(44), 'R', "every class's lineage walked by name and its members re-derived; all classes sorted"),
 ('F: enums', j(45), c(45), 'S', 'small'),
 ('F: databases', j(46), c(46), 'S', 'includes, store references by name, array rules, join tables, milestoning'),
 ('F: mappings, runtimes, services, data spaces', j(47)+j(48)+j(49)+j(33)+j(32), c(47)+c(48)+c(49)+c(33)+c(32), 'S', 'small'),
]
tot={'R':[0,0],'S':[0,0],'K':[0,0]}
chrome_split_nr = None
for label,jv,cv,mark,why in rows:
    js='' if jv is None else f'{jv:6.2f}'
    cs='' if cv is None else f'{cv:6.2f}'
    print(f"| {label} | {js} | {cs} | {mark} | {why} |")
    if mark in tot:
        if jv is not None: tot[mark][0]+=jv
        if cv is not None and cv==cv: tot[mark][1]+=cv
# Chromium: name resolution split by the JVM's share; classes' parts by the JVM's shares
nr_c=c(2); nrb_share=j(60)/j(2)
tot['R'][1]+=nr_c*(1-nrb_share); tot['K'][1]+=nr_c*nrb_share
cl_c=c(58); cl_j=j(34)+j(35)+j(36)+j(37)+j(38)
for i,mk in ((34,'R'),(35,'S'),(36,'K'),(37,'K'),(38,'S')):
    tot[mk][1]+=cl_c*j(i)/cl_j
print()
mid_j=j(50)-j(1); mid_c=c(50)-c(1)
print('middle (compile less the door): JVM %.1f, Chromium %.1f'%(mid_j,mid_c))
for k in 'RSK': print(k, 'JVM %.1f  Chromium %.1f (name resolution and classes split by the JVM shares)'%tuple(tot[k]))
print('sum', 'JVM %.1f Chromium %.1f'%(sum(v[0] for v in tot.values()), sum(v[1] for v in tot.values())))
print('door JVM %.1f Chromium %.1f; compileModel whole JVM %.1f Chromium %.1f'%(j(1),c(1),j(50),c(50)))
print('swap: compileModel whole JVM %.1f -> %.1f; Chromium %.1f -> %.1f; bound model built (both builds) JVM %.2f Chromium %.2f'%(j(50),JS.get(50,0),c(50),CS.get(50,0),JS.get(61,0),CS.get(61,0)))
