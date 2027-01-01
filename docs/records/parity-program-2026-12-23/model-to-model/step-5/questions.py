# questions.py <folder>: what legend-engine answers for a JSON record's @type; writes j.pure and args for
# tools/engine-runner:testable (answers.txt beside this: legend-engine 4.145.0, run 2026-12-30)
import json, re, sys
P=sys.argv[1]+'/'
SRC='''Class s::Loc { zip: String[1]; coord: String[1]; }
Class s::Street extends s::Loc { street: String[1]; }
Class s::Lane extends s::Street { lane: String[0..1]; }
Class s::Road extends s::Loc { road: String[1]; }
Class o::Street extends s::Loc { street: String[1]; }
'''
ST="if($src->instanceOf(s::Street), |$src->cast(@s::Street).street, |'unknown')"
T='Class t::T { zip: String[1]; addr: String[1]; }'
T2='Class t::T { zip: String[1]; addr: String[1]; more: String[1]; }'
g=lambda t: 't::T.all()->graphFetch(#{t::T{%s}}#)->serialize(#{t::T{%s}}#)'%(t,t)
R=lambda *rs: [dict(zip=str(i+1),coord='c%d'%(i+1),**r) for i,r in enumerate(rs)]
ty=lambda v,**k: {'@type':v,**k}
# name: (target classes, sets, query, records)
C={
 'none':   (T,'*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s }'%ST,g('zip,addr'),R({},ty('s::Street',street='st'))),
 'road':   (T,'*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s }'%ST,g('zip,addr'),R(ty('s::Road',road='rd'))),
 'lane':   (T,'*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s }'%ST,g('zip,addr'),R(ty('s::Lane',street='st',lane='ln'))),
 'nothing':(T,'*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s }'%ST,g('zip,addr'),R(ty('s::Nothing',street='st'))),
 'simple': (T,'*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s }'%ST,g('zip,addr'),R(ty('Street',street='st'))),
 'simplelane': (T,'*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s }'%ST,g('zip,addr'),R(ty('Lane',street='st'))),
 'nul':    (T,'*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s }'%ST,g('zip,addr'),R(ty(None,street='st'))),
 'own':    (T,'*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s }'%ST,g('zip,addr'),R(ty('s::Loc'),ty('Loc'))),
 'laneasked': (T2,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s, more: if($src->instanceOf(s::Lane), |'lane', |'no') }"%ST,g('zip,addr,more'),R(ty('s::Lane',street='st'),ty('Lane',street='st'),ty('s::Street',street='st'))),
 'both':   (T2,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s, more: if($src->instanceOf(o::Street), |'other', |'no') }"%ST,g('zip,addr,more'),R(ty('s::Street',street='st'),ty('o::Street',street='st'))),
 'bothsimple': (T2,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s, more: if($src->instanceOf(o::Street), |'other', |'no') }"%ST,g('zip,addr,more'),R(ty('Street',street='st'))),
 'bothone': (T2,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s, more: if($src->instanceOf(o::Street), |'other', |'no') }"%ST,g('zip'),R(ty('Street',street='st'))),
 'cast':   (T,'*t::T: Pure { ~src s::Loc zip: $src.zip, addr: $src->cast(@s::Street).street }',g('zip,addr'),R(ty('s::Street',street='st'),{})),
}
def packed(text,pk):
    for k in ('s','t','o'): text=re.sub(r'(?<![\w:])%s::'%k,'%s::%s::'%(pk,k),text)
    return text
def typed(records,pk):
    out=[]
    for r in records:
        r=dict(r)
        if isinstance(r.get('@type'),str) and '::' in r['@type']: r['@type']=pk+'::'+r['@type']
        out.append(r)
    return out
pure=[];mp=[];rt=[];svc=[];args=[]
for n,(tc,ts,q,records) in C.items():
    pk=n
    pure.append(packed(SRC+tc+'\n',pk))
    mp.append(packed('Mapping t::M ( %s )\n'%ts,pk))
    rt.append(packed("Runtime t::R { mappings: [ t::M ]; connections: [ ModelStore: [ j: #{ JsonModelConnection { class: s::Loc; url: 'data:application/json,%s'; } }# ] ]; }\n",pk)%json.dumps(typed(records,pk),separators=(',',':')))
    svc.append(packed('''Service demo::S_%s
{
  pattern: '/demo/%s';
  documentation: 'x';
  execution: Single { query: |%s; mapping: t::M; runtime: t::R; }
  testSuites: [ s_%s: { tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[]'; }#; }# ] } ] } ]
}
'''%(pk,pk.lower(),q,pk),pk)); args.append('--testable=demo::S_'+pk)
open(P+'j.pure','w').write('###Pure\n'+''.join(pure)+'###Mapping\n'+''.join(mp)+'###Runtime\n'+''.join(rt)+'###Service\n'+''.join(svc))
open(P+'args','w').write(' '.join(args)); print(len(args),'questions')
