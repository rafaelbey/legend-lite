import os,re,sys,collections
root=sys.argv[1]
models=[]
for dp,dn,fns in os.walk(root):
    if '/.git' in dp: continue
    for f in fns:
        if f.endswith('.emit.yaml'): models.append(os.path.join(dp,f))
feat=collections.Counter(); dom=collections.Counter(); cx=collections.Counter(); stores=collections.Counter()
tot=collections.Counter(); grp=collections.Counter()
permodel=[]
for y in sorted(models):
    s=open(y,encoding='utf-8',errors='replace').read()
    name=os.path.basename(y)[:-10]
    group=y.split('/src/test/resources/')[1].split('/')[0] if '/src/test/resources/' in y else '?'
    mod=y.split(root+'/')[1].split('/')[1]
    # features block
    fs=[]
    m=re.search(r'^features:\s*\n((?:\s+-\s+.*\n)+)',s,re.M)
    if m: fs=[x.strip()[2:].strip() for x in m.group(1).splitlines()]
    for f in fs:
        feat[f]+=1; dom[f.split(':')[0]]+=1
    m=re.search(r'^complexity:\s*(\S+)',s,re.M); cx[m.group(1) if m else '?']+=1
    # pure files beside
    d=os.path.join(os.path.dirname(y),name)
    txt=''
    npure=0
    if os.path.isdir(d):
        for dp2,dn2,fn2 in os.walk(d):
            for f in fn2:
                if f.endswith('.pure'):
                    npure+=1; txt+=open(os.path.join(dp2,f),encoding='utf-8',errors='replace').read()+'\n'
    # count testables statically
    c=collections.Counter()
    c['pure_files']=npure
    c['lines']=txt.count('\n')
    c['services']=len(re.findall(r'^Service\s+',txt,re.M))
    c['mappings']=len(re.findall(r'^Mapping\s+',txt,re.M))
    c['functions']=len(re.findall(r'^function\s+',txt,re.M))
    c['testSuites_blocks']=len(re.findall(r'\btestSuites\s*:',txt))
    c['legacy_MappingTests']=len(re.findall(r'^\s*MappingTests\s*$',txt,re.M))
    c['legacy_service_test']=len(re.findall(r'\btest\s*:\s*(Single|Multi)',txt))
    c['asserts_EqualToJson']=len(re.findall(r'\bEqualToJson\b',txt))
    c['asserts_EqualTo']=len(re.findall(r'\bEqualTo\b(?!Json|TDS)',txt))
    c['asserts_EqualToTDS']=len(re.findall(r'\bEqualToTDS\b',txt))
    c['asserts_other']=len(re.findall(r'\b(AssertFail|AssertPass)\b',txt))
    c['func_tests']=len(re.findall(r'^\s*\w+\s*\|\s*[\w:]+\(.*\)\s*=>',txt,re.M))
    for k,v in c.items(): tot[k]+=v
    grp[(mod,group)]+=1
    permodel.append((mod,group,name,len(fs),c))
print('models',len(models))
print('by module/group:'); [print(f'  {v:3d} {k}') for k,v in sorted(grp.items(),key=lambda x:-x[1])]
print('complexity',dict(cx))
print('totals',dict(tot))
print('distinct features',len(feat),'by domain',{d:len([f for f in feat if f.split(":")[0]==d]) for d in sorted(dom)})
print('models with any test construct', sum(1 for m in permodel if m[4]['testSuites_blocks']+m[4]['legacy_MappingTests']+m[4]['legacy_service_test']+m[4]['func_tests']>0))
print('\nfeatures by domain (models tagged):')
for d in sorted(set(f.split(':')[0] for f in feat)):
    print(' ',d+':', ', '.join(f"{f.split(':',1)[1]}({feat[f]})" for f in sorted(feat) if f.split(':')[0]==d))

# how thinly the models cover and stack their features
core_domains=('mapping','store','milestoning','grammar')
core=[f for f in feat if f.split(':')[0] in core_domains]
print('\nmapping/store/milestoning/grammar features used',len(core),'in exactly one model',sum(1 for f in core if feat[f]==1))
stack=collections.Counter()
for y in sorted(models):
    s=open(y,encoding='utf-8',errors='replace').read()
    m=re.search(r'^features:\s*\n((?:\s+-\s+.*\n)+)',s,re.M)
    fs=[x.strip()[2:].strip() for x in m.group(1).splitlines()] if m else []
    stack[sum(1 for x in fs if x.split(':')[0] in core_domains)]+=1
print('models by how many of those features each stacks',sorted(stack.items()))
