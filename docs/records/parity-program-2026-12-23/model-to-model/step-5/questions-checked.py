# questions-checked.py <folder>: what legend-engine shows as the source of a checked object whose record is asked its
# class; writes j.pure and args for tools/engine-runner:testable (answers-checked.txt beside this: legend-engine
# 4.145.0, run 2026-12-30; a line a record: its source's value, then its own)
import json, re, sys
P=sys.argv[1]+'/'
SRC='''Class s::Loc { zip: String[1]; coord: String[1]; }
Class s::Street extends s::Loc { street: String[1]; }
Class s::Lane extends s::Street { lane: String[0..1]; }
Class s::Road extends s::Loc { road: String[1]; }
Class s::Mid extends s::Loc { mid: String[1]; }
Class s::Zed extends s::Mid { zed: String[0..1]; }
Class s::Firm { name: String[1]; staff: s::P[*]; }
Class s::P { fullName: String[1]; }
Class s::PA extends s::P { aName: String[1]; }
Class s::PB extends s::P { bName: String[1]; }
'''
ST="if($src->instanceOf(s::Street), |$src->cast(@s::Street).street, |'unknown')"
T='Class t::T { zip: String[1]; addr: String[1]; }'
TA='Class t::T { addr: String[1]; }'
TO='Class t::T { zip: String[1]; addr: String[0..1]; }'
TF='Class t::T { legalName: String[1]; as: t::Person[*]; }\nClass t::Person { name: String[1]; }'
g=lambda t: 't::T.all()->graphFetchChecked(#{t::T{%s}}#)->serialize(#{t::T{%s}}#)'%(t,t)
R=lambda *rs: [dict(zip=str(i+1),coord='c%d'%(i+1),**r) for i,r in enumerate(rs)]
ty=lambda v,**k: {'@type':v,**k}
LOCS=R({},ty('s::Street',street='st'),ty('s::Lane',street='ln st',lane='ln'),ty('s::Road',road='rd'))
MIDS=R({},ty('s::Mid',mid='md'),ty('s::Zed',mid='zd md',zed='zd'))
FIRM=[{'name':'GS','staff':[ty('s::PA',fullName='Rob T',aName='A1'),ty('s::PB',fullName='Den T',bName='B'),{'fullName':'Di T'}]}]
# name: (target classes, sets, query, the connection's class, records)
C={
 'one':   (T,'*t::T: Pure { ~src s::Loc zip: $src.zip, addr: %s }'%ST,g('zip,addr'),'s::Loc',LOCS),
 'two':   (T,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: if($src->instanceOf(s::Street), |$src->cast(@s::Street).street, |if($src->instanceOf(s::Road), |$src->cast(@s::Road).road, |$src->cast(@s::Loc).coord)) }",g('zip,addr'),'s::Loc',LOCS),
 'low':   (T,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: if($src->instanceOf(s::Lane), |$src->cast(@s::Lane).street, |'none') }",g('zip,addr'),'s::Loc',LOCS),
 'base':  (T,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: if($src->instanceOf(s::Street), |$src->cast(@s::Street).coord, |'none') }",g('zip,addr'),'s::Loc',LOCS),
 'only':  (TA,"*t::T: Pure { ~src s::Loc addr: if($src->instanceOf(s::Street), |$src->cast(@s::Street).zip, |'none') }",g('addr'),'s::Loc',LOCS),
 'match': (T,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: $src->match([s: s::Street[1]|$s.street, r: s::Road[1]|$r.road, l: s::Loc[1]|$l.coord]) }",g('zip,addr'),'s::Loc',LOCS),
 'flags': (T,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: if($src->instanceOf(s::Road), |'a road', |'none') }",g('zip,addr'),'s::Loc',LOCS),
 # a record asked or read as a class and as one under it: the source shows what was read as ONE of them, the first by
 # the classes' names that the record is of (a Lane's is the Lane's, a Zed's is the Mid's)
 'nested': (TO,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: $src->match([l: s::Lane[1]|$l.lane, s: s::Street[1]|$s.street, o: s::Loc[1]|'x']) }",g('zip,addr'),'s::Loc',LOCS),
 'nestedifs': (TO,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: if($src->instanceOf(s::Lane), |$src->cast(@s::Lane).lane, |if($src->instanceOf(s::Street), |$src->cast(@s::Street).street, |'x')) }",g('zip,addr'),'s::Loc',LOCS),
 'upperfirst': (TO,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: if($src->instanceOf(s::Street), |$src->cast(@s::Street).street + if($src->instanceOf(s::Lane), |$src->cast(@s::Lane).lane->toOne(), |''), |'x') }",g('zip,addr'),'s::Loc',LOCS),
 'lowerasked': (TO,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: if($src->instanceOf(s::Street), |$src->cast(@s::Street).street + if($src->instanceOf(s::Lane), |'l', |''), |'x') }",g('zip,addr'),'s::Loc',LOCS),
 'bynames': (TO,"*t::T: Pure { ~src s::Loc zip: $src.zip, addr: $src->match([z: s::Zed[1]|$z.zed, m: s::Mid[1]|$m.mid, o: s::Loc[1]|'x']) }",g('zip,addr'),'s::Loc',MIDS),
 'list':  (TF,"*t::T: Pure { ~src s::Firm legalName: $src.name, as[A]: $src.staff->filter(e|$e->instanceOf(s::PA))->cast(@s::PA) }\n t::Person[A]: Pure { ~src s::PA name: $src.fullName + ' ' + $src.aName }",g('legalName,as{name}'),'s::Firm',FIRM),
 'listbase': (TF,"*t::T: Pure { ~src s::Firm legalName: $src.name, as[A]: $src.staff->filter(e|$e->instanceOf(s::PA))->cast(@s::PA) }\n t::Person[A]: Pure { ~src s::PA name: $src.fullName }",g('legalName,as{name}'),'s::Firm',FIRM),
}
def packed(text,pk):
    for k in ('s','t'): text=re.sub(r'(?<![\w:])%s::'%k,'%s::%s::'%(pk,k),text)
    return text
def typed(records,pk):
    if isinstance(records,list): return [typed(r,pk) for r in records]
    if isinstance(records,dict):
        return {k:(pk+'::'+v if k=='@type' and isinstance(v,str) and '::' in v else typed(v,pk)) for k,v in records.items()}
    return records
pure=[];mp=[];rt=[];svc=[];args=[]
for n,(tc,ts,q,cls,records) in C.items():
    pk=n
    pure.append(packed(SRC+tc+'\n',pk))
    mp.append(packed('Mapping t::M ( %s )\n'%ts,pk))
    rt.append(packed("Runtime t::R { mappings: [ t::M ]; connections: [ ModelStore: [ j: #{ JsonModelConnection { class: "+cls+"; url: 'data:application/json,%s'; } }# ] ]; }\n",pk)%json.dumps(typed(records,pk),separators=(',',':')))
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
