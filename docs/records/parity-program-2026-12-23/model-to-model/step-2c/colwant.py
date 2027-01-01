# colwant.py <answers of col.q>: against the right ones, written here
import json,sys
W={
'beside_t':'[[1, a, Ann, 30], [2, null, Bob, null], [3, c, Cy, 12], [4, d, null, null]]',
'beside_g':[{"k":1,"n":"a","v":"Ann","a":30},{"k":2,"n":None,"v":"Bob","a":None},{"k":3,"n":"c","v":"Cy","a":12},{"k":4,"n":"d","v":None,"a":None}],
'beside_f':'[[1, Ann], [3, Cy]]','whole_t':'[[1, Ann, Rome], [2, Bob, Oslo], [3, Cy, null], [4, null, null]]',
'whole_g':[{"k":1,"p":{"fn":"Ann","c":"Rome","os":[{"it":"pen","q":2},{"it":"ink","q":1}],"ts":["x","y"]}},{"k":2,"p":{"fn":"Bob","c":"Oslo","os":[],"ts":[]}},{"k":3,"p":{"fn":"Cy","c":None,"os":[{"it":"cup","q":30}],"ts":[]}},{"k":4,"p":None}],
'whole_os':'[[1, ink], [1, pen], [2, null], [3, cup], [4, null]]','whole_e':'[[1], [3]]','whole_n':'[[1, 2], [2, 0], [3, 1], [4, 0]]',
'two_t':'[[1, Acme, Zed, Acme, Zed], [2, Bolt, null, Bolt, null], [3, null, Yak, null, Yak], [4, null, Xen, null, Xen]]',
'two_g':[{"k":1,"a":"Acme","b":"Zed","fa":{"nm":"Acme"},"fb":{"nm":"Zed"}},{"k":2,"a":"Bolt","b":None,"fa":{"nm":"Bolt"},"fb":None},{"k":3,"a":None,"b":"Yak","fa":None,"fb":{"nm":"Yak"}},{"k":4,"a":None,"b":"Xen","fa":None,"fb":{"nm":"Xen"}}],
'joined_t':'[[1, Seven, Seven], [2, null, null], [3, null, null], [4, Seven, Seven]]',
'joined_g':[{"k":1,"v":"Seven","f":{"nm":"Seven"}},{"k":2,"v":None,"f":None},{"k":3,"v":None,"f":None},{"k":4,"v":"Seven","f":{"nm":"Seven"}}],
'kept_t':'[[1, Ann]]','kept_g':[{"k":1,"v":"Ann"}],
'lists_t':'[[1, 2, 3, true, pen,ink], [2, 0, 0, false, ], [3, 1, 30, true, cup], [4, 0, 0, false, ]]',
'lists_g':[{"k":1,"n":2,"s":3,"e":True,"i":"pen,ink"},{"k":2,"n":0,"s":0,"e":False,"i":""},{"k":3,"n":1,"s":30,"e":True,"i":"cup"},{"k":4,"n":0,"s":0,"e":False,"i":""}],
'up_t':'[[1, Ann, Acme], [2, Bob, Bolt], [3, Cy, null], [4, null, null]]',
'up_g':[{"a":1,"b":"Ann","f":{"x":"Acme"}},{"a":2,"b":"Bob","f":{"x":"Bolt"}},{"a":3,"b":"Cy","f":None},{"a":4,"b":None,"f":None}],
'bare_t':'[[Ann]]','bare_g':'!!','straight_t':'[[1, Ann, Acme, Zed], [2, Bob, Bolt, null], [3, Cy, null, Yak], [4, null, null, Xen]]'}
b=sys.argv[1]; got={}
for l in open(b):
    if l.startswith(('P col/','col/')): k,_,v=l[l.index('col/')+4:].rstrip('\n').partition(' = '); got[k]=v
n={'right':0,'refused':0,'WRONG':0}
for k,w in W.items():
    g=got.get(k,'none')
    if isinstance(w,str): r='right' if (g.startswith('!!') if w=='!!' else g==w) else 'refused' if g.startswith('!!') else 'WRONG'
    elif g.startswith('!!'): r='refused'
    else:
        try: r='right' if sorted(json.dumps(x[0],sort_keys=True) for x in json.loads(g))==sorted(json.dumps(x,sort_keys=True) for x in w) else 'WRONG'
        except Exception as e: r='WRONG'
    n[r]+=1
    if r!='right': print(r,k,g[:170])
print(n,'of',len(W))
