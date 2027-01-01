# twins.py <repository> <out.pure> [twice|union]: every service of the stress corpus asked of a copy of its classes, each mapped in Pure from the
# original (twice: a copy of the copy; union: two halves put together); the expected rows are the original's. How to run it: MODEL-TO-MODEL-WORKING.md
import re,glob,sys,json,os
R,OUT=sys.argv[1],sys.argv[2]
MODE=sys.argv[3] if len(sys.argv)>3 else 'plain'
S=R+'/core/src/test/resources/stress/'
layout=json.load(open(R+'/core/src/test/resources/com/legend/integration/stress-layout.json')) if os.path.exists(R+'/core/src/test/resources/com/legend/integration/stress-layout.json') else {'linked_projects':[]}
files=[]
LINKED=['core-types','core-tenor','core-fx','core-ratings','core-instrument','core-calendar','core-units','core-account','core-geo','fee-core','index-core']
for p in LINKED: files.append(R+'/projects/'+p+'/model.pure')
EXCL=set(re.findall(r'"([\w.-]+\.pure)"',open(R+'/core/src/test/java/com/legend/integration/StressExclusions.java').read()))
files+=[p for p in sorted(glob.glob(S+'*.pure')) if os.path.basename(p) not in EXCL]
def strip(t):
    # comments out, strings kept
    out=[];i=0;n=len(t)
    while i<n:
        c=t[i]
        if c=="'":
            j=i+1
            while j<n and t[j]!="'": j+=2 if t[j]=='\\' else 1
            out.append(t[i:j+1]); i=j+1
        elif t.startswith('//',i):
            j=t.find('\n',i); i=n if j<0 else j
        elif t.startswith('/*',i):
            j=t.find('*/',i); i=n if j<0 else j+2
        else: out.append(c); i+=1
    return ''.join(out)
def close(t,i,a='{',b='}'):
    d=0
    while i<len(t):
        c=t[i]
        if c=="'":
            i+=1
            while t[i]!="'": i+=2 if t[i]=='\\' else 1
        elif c==a: d+=1
        elif c==b:
            d-=1
            if d==0: return i
        i+=1
    raise Exception('no close')
classes={}; assoc=[]; order=[]
head=re.compile(r'^(Class|Association)\s+(?:<<([^>]*)>>\s*)?(?:\{[^}]*\}\s*)?([\w:$]+)(<[^>]*>)?([^\{]*?)\{',re.M)
for f in files:
    b=os.path.basename(f)
    if re.match(r'9[2-9]|94|99',b) and 'service' in b: pass
    raw=open(f,encoding='utf-8').read()
    if not re.search(r'^(Class|Association)\s',raw,re.M): continue
    t=strip(raw)
    for m in head.finditer(t):
        k,ster,name,gen,rest=m.groups(); o=m.end()-1; e=close(t,o); body=t[o+1:e]
        if gen: continue
        rest=re.sub(r'\[.*\]','',rest,flags=re.S)
        sup=[x.strip() for x in rest.replace('extends','',1).split(',') if x.strip()] if 'extends' in rest else []
        (classes.__setitem__(name,(ster or '',sup,body)) if k=='Class' else assoc.append((name,ster or '',body)))
        if k=='Class': order.append(name)
dated={c for c,(s,_,_) in classes.items() if 'temporal.' in s}
ch=True
while ch:
    ch=False
    for c,(s,sup,_) in classes.items():
        if c not in dated and any(x in dated for x in sup): dated.add(c); ch=True
twins={c for c in classes if c not in dated}
# the members of a class: (kind, text) with kind 'p' (name, type, mult, default) or 'd' (derived)
def members(body):
    i=0; out=[]
    while True:
        while i<len(body) and body[i] in ' \t\r\n;': i+=1
        if i>=len(body): return out
        m=re.compile(r"(?:<<[^>]*>>\s*)?(?:\{[^}]*\}\s*)?(?:\((?:shared|composite|none)\)\s*)?('(?:[^'\\]|\\.)*'|[\w$]+)\s*").match(body,i)
        if not m: raise Exception('member? '+body[i:i+80])
        n=m.group(1); j=m.end()
        if body[j]=='(':
            e=close(body,j,'(',')'); args=body[j:e+1]; o=body.index('{',e); z=close(body,o); q=body.index(';',z)
            out.append(('d',n,args,body[o:z+1],body[z+1:q].strip().lstrip(':').strip())); i=q+1
        else:
            q=body.index(';',j) if ';' in body[j:] else len(body); d=body[j:q].strip().lstrip(':').strip()
            mm=re.match(r'([\w:]*(?:~\w+)?(?:<.*>|\(.*\))?)\s*(\[[^\]]*\])\s*(?:=.*)?$',d,re.S)
            if not mm: raise Exception('type? '+d[:80])
            out.append(('p',n,mm.group(1),mm.group(2))); i=q+1
mem={c:members(classes[c][2]) for c in twins}
for name,ster,body in assoc:
    if 'temporal' in ster: continue
    ps=[x for x in members(body) if x[0]=='p']
    if len(ps)!=2: continue
    (_,n1,t1,m1),(_,n2,t2,m2)=ps
    if t1 in twins and t2 in twins:
        mem[t2].append(('p',n1,t1,m1)); mem[t1].append(('p',n2,t2,m2))
ref=re.compile(r'(?<![\w:$])((?:\w+::)+\w+)')
def tw(t): return ref.sub(lambda m:'tw::'+m.group(1) if m.group(1) in twins else m.group(1),t)
def allp(c,seen=()):
    out=[]; names=set()
    for x in mem[c]:
        if x[0]=='p' and x[1] not in names: names.add(x[1]); out.append(x)
    for s in classes[c][1]:
        if s in twins:
            for x in allp(s):
                if x[1] not in names: names.add(x[1]); out.append(x)
    return out
w=open(OUT,'w',encoding='utf-8'); w.write('###Pure\n')
def classtext(PRE):
  def tw(t): return ref.sub(lambda m:PRE+m.group(1) if m.group(1) in twins else m.group(1),t)
  for c in order:
      if c not in twins: continue
      sup=[s for s in classes[c][1]]
      w.write('Class '+PRE+'%s%s\n{\n'%(c,(' extends '+', '.join(tw(s) for s in sup)) if sup else ''))
      names=set()
      for x in mem[c]:
          if x[1] in names: continue
          if x[0]=='p':
              if x[2] in dated: continue
              names.add(x[1]); w.write('  %s: %s%s;\n'%(x[1],tw(x[2]),x[3]))
          else: names.add(x[1]); w.write('  %s%s %s : %s;\n'%(x[1],tw(x[2]),tw(x[3]),tw(x[4])))
      w.write('}\n')
classtext('tw::')
if MODE=='twice': classtext('tv::')
w.write('###Mapping\nMapping stress::Twin\n(\n  include stress::AllMapping\n')
def mapping(incl):
    for c in order:
        if c not in twins: continue
        ls=['%s: $src.%s'%(x[1],x[1]) for x in allp(c) if x[2] not in dated]
        if not ls: continue
        if MODE=='union':
            # two halves of the source's objects, put together again: every object once
            key=[x for x in allp(c) if x[3].replace(' ','') in ('[1]','[1..1]') and x[2] in ('String','Integer')]
            if key:
                k,t=key[0][1],key[0][2]; h="$src.%s->contains('1')"%k if t=='String' else '$src.%s->mod(2) == 1'%k
                w.write('  *tw::%s: Operation { meta::pure::router::operations::union_OperationSetImplementation_1__SetImplementation_MANY_(%s_a, %s_b) }\n'%(c,setid(c),setid(c)))
                w.write('  tw::%s[%s_a]: Pure { ~src %s ~filter %s %s }\n'%(c,setid(c),c,h,', '.join(ls)))
                w.write('  tw::%s[%s_b]: Pure { ~src %s ~filter !(%s) %s }\n'%(c,setid(c),c,h,', '.join(ls)))
                continue
        w.write('  *tw::%s: Pure { ~src %s %s }\n'%(c,c,', '.join(ls)))
        if MODE=='twice': w.write('  *tv::%s: Pure { ~src tw::%s %s }\n'%(c,c,', '.join(ls)))
def setid(c): return 'tw_'+c.replace('::','_')
mapping('stress::AllMapping')
w.write(')\n###Runtime\nRuntime stress::TwinRT { mappings: [ stress::Twin ]; connections: [ store::DB: [ environment: store::Conn ] ]; }\n###Service\n')
n=0; skipped={}
names=[]
for f in sorted(glob.glob(S+'*.pure')):
    if os.path.basename(f) in EXCL: continue
    t=open(f,encoding='utf-8').read()
    if '###Service' not in t: continue
    heads=[m.start() for m in re.finditer(r'^Service ',t,re.M)]
    for i,h in enumerate(heads):
        e=heads[i+1] if i+1<len(heads) else len(t)
        s=t[h:e]; k=re.search(r'^###',s,re.M); s=s[:k.start()] if k else s
        nm=re.match(r'Service\s+(?:<<[^>]*>>\s*)?(?:\{[^}]*\}\s*)?([\w:]+)',s)
        if not nm: skipped['head']=skipped.get('head',0)+1; continue
        nm=nm.group(1)
        if not re.search(r'mapping:\s*stress::AllMapping;\s*runtime:\s*stress::RT;',s): skipped['other mapping']=skipped.get('other mapping',0)+1; continue
        q0=s.index('query:'); q1=re.search(r'mapping:\s*stress::AllMapping;\s*runtime:\s*stress::RT;',s).start()
        q=s[q0:q1]; q2=tw(q)
        if MODE=='twice': q2=q2.replace('tw::','tv::')
        if q2==q: skipped['no class']=skipped.get('no class',0)+1; continue
        if any(c in q for c in dated): skipped['dated']=skipped.get('dated',0)+1; continue
        new='TW_'+nm.split('::')[-1]
        x=s[:q0]+q2+s[q1:]
        x=re.sub(r'mapping:\s*stress::AllMapping;\s*runtime:\s*stress::RT;','mapping: stress::Twin;\n        runtime: stress::TwinRT;',x,count=1)
        x=x.replace(nm,'stress::'+new,1); x=re.sub(r"pattern:\s*'([^']*)'",lambda m:"pattern: '/tw%s'"%m.group(1),x,count=1)
        w.write(x if x.endswith('\n') else x+'\n'); n+=1; names.append((new,nm))
w.close(); print(len(twins),'classes',len(assoc),'associations',n,'services; skipped',skipped)
json.dump(names,open(OUT+'.names.json','w'))
