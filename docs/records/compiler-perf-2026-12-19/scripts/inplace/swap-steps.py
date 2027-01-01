# The in-place spike: each step's median without and with the swap, on both hosts (the audit of #403, 2026-12-20)
import glob,statistics,re,sys
import os
B=os.path.join(os.path.dirname(os.path.abspath(__file__)),'results')+'/'
def load(pat):
    runs={}; labels={}
    for f in sorted(glob.glob(B+pat)):
        txt=open(f).read().replace('crossOriginIsolated=true | ','')
        for line in txt.splitlines():
            m=re.match(r'^(\d+)\t([\d.]+)\t(.*)$',line)
            if m:
                runs.setdefault(int(m.group(1)),[]).append(float(m.group(2))); labels[int(m.group(1))]=m.group(3)
    return {k:statistics.median(v) for k,v in runs.items()}, labels, runs
J,LJ,RJ=load('p2-jvm-noswap-*.txt'); C,LC,RC=load('p2-chrome-noswap-*.txt')
JS,LJS,RJS=load('p2-jvm-swap-*.txt'); CS,LCS,RCS=load('p2-chrome-swap-*.txt')
keys=sorted(set(J)|set(C)|set(JS)|set(CS))
print("%3s %-70s %8s %8s %8s | %8s %8s %8s"%("i","label","J","JS","JS-J","C","CS","CS-C"))
for k in keys:
    lab=LJ.get(k) or LC.get(k) or LJS.get(k) or LCS.get(k)
    f=lambda d: d.get(k,float('nan'))
    print("%3d %-70s %8.2f %8.2f %8.2f | %8.2f %8.2f %8.2f"%(k,lab[:70],f(J),f(JS),f(JS)-f(J),f(C),f(CS),f(CS)-f(C)))
cl_j=sum(J[i] for i in (34,35,36,37,38))
print("classes JVM sum", cl_j, "Chromium whole c58", C.get(58), "J58", J.get(58))
for name,ids in (("annotations",(34,)),("supertypes+constraints",(35,38)),("properties+derived",(36,37))):
    s=sum(J[i] for i in ids); print("%-25s JVM %.3f  Chromium split %.3f"%(name,s,C[58]*s/cl_j))
print("NR chromium", C[2], "decl", C[2]*(1-J[60]/J[2]), "bodies", C[2]*J[60]/J[2])
print()
leaf=[k for k in keys if k not in (3,18,50,51,52,53,54,55,57,58,60,61,1)]
for nm,A,Bd,excl in (("JVM",J,JS,(10,36)),("Chromium",C,CS,(10,))):
    tot=sum(Bd.get(k,0)-A.get(k,0) for k in leaf if k not in excl and k in A and k in Bd)
    neg=sum(min(0,Bd.get(k,0)-A.get(k,0)) for k in leaf if k not in excl and k in A and k in Bd)
    print(nm,"net change of leaf steps excluding",excl,"%.2f"%tot,"sum of decreases %.2f"%neg)
print("JVM: whole diff %.2f, build %.2f -> implied saving %.2f"%(JS[50]-J[50],JS[61],JS[61]-(JS[50]-J[50])))
print("Chromium: whole diff %.2f, build %.2f -> implied saving %.2f"%(CS[50]-C[50],CS[61],CS[61]-(CS[50]-C[50])))
# middle only (whole less door)
print("JVM middle diff %.2f ; Chromium middle diff %.2f"%((JS[50]-JS[1])-(J[50]-J[1]),(CS[50]-CS[1])-(C[50]-C[1])))
# chromium classes whole excluding build share?
print("C58 diff %.2f; c10 diff %.2f; sum %.2f"%(CS[58]-C[58],CS[10]-C[10],CS[58]-C[58]+CS[10]-C[10]))
# per-run spreads for the whole
for nm,R in (("J",RJ),("JS",RJS),("C",RC),("CS",RCS)):
    print(nm,"whole runs",sorted(R[50]))
