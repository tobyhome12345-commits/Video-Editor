"""Works out which parts of the libraries the device tests need that the slimmed app would leave out, as rules for
app/keep-tests.pro. Only needed when a test crashes with NoSuchMethodError or NoClassDefFoundError:
test_keeps.py <slim app.apk> <app built with isMinifyEnabled = false.apk> <test.apk>
"""
import struct,sys,zipfile
def dexes(p):
    z=zipfile.ZipFile(p); return [z.read(n) for n in z.namelist() if n.endswith('.dex')]
def uleb(b,o):
    r=s=0
    while True:
        x=b[o]; o+=1; r|=(x&127)<<s; s+=7
        if x<128: return r,o
class Dex:
    def __init__(d,b):
        u=lambda o,n:struct.unpack_from('<%dI'%n,b,o)
        ss,so,ts,to,ps,po,fs,fo,ms,mo,cs,co=u(56,12); T=[]
        def st(i):
            o=u(so+4*i,1)[0]; _,o=uleb(b,o); return b[o:b.index(0,o)].decode('utf8','replace')
        d.types=T=[st(u(to+4*i,1)[0]) for i in range(ts)]
        def proto(i):
            _,r,p=u(po+12*i,3); a=[]
            if p: n=u(p,1)[0]; a=[T[x] for x in struct.unpack_from('<%dH'%n,b,p+4)]
            return '('+''.join(a)+')'+T[r]
        P=[proto(i) for i in range(ps)]
        d.fields=[]; d.methods=[]
        for i in range(fs): c,t,n=struct.unpack_from('<HHI',b,fo+8*i); d.fields.append((T[c],st(n),T[t]))
        for i in range(ms): c,p,n=struct.unpack_from('<HHI',b,mo+8*i); d.methods.append((T[c],st(n),P[p]))
        d.classes={}
        for i in range(cs):
            c,_,sup,itf,_,_,cd,_=u(co+32*i,8); par=[T[sup]] if sup!=0xffffffff else []
            if itf: n=u(itf,1)[0]; par+=[T[x] for x in struct.unpack_from('<%dH'%n,b,itf+4)]
            mem=set()
            if cd:
                o=cd; n=[]
                for _ in range(4): x,o=uleb(b,o); n.append(x)
                for k in (0,1):
                    j=0
                    for _ in range(n[k]): x,o=uleb(b,o); _,o=uleb(b,o); j+=x; mem.add(d.fields[j][1:])
                for k in (2,3):
                    j=0
                    for _ in range(n[k]): x,o=uleb(b,o); _,o=uleb(b,o); _,o=uleb(b,o); j+=x; mem.add(d.methods[j][1:])
            d.classes[T[c]]=(par,mem)
app={}
for p in dexes(sys.argv[1]): app.update(Dex(p).classes)
full={}
for p in dexes(sys.argv[2]): full.update(Dex(p).classes)
test=[Dex(b) for b in dexes(sys.argv[3])]; own={}
for t in test: own.update(t.classes)
def find(where,c,m):
    seen=[c]
    for x in seen:
        d=where.get(x)
        if d:
            if m in d[1]: return x
            seen+=d[0]
miss={}
for t in test:
    for c in t.types:
        c=c.lstrip('[')
        if c[0]=='L' and c in full and c not in app and c not in own: miss.setdefault(c,set())
    for c,*m in t.fields+t.methods:
        m=tuple(m)
        h=find(full,c,m)
        if h and not find(app,c,m): miss.setdefault(h,set()).add(m)
j=lambda x:x[1:-1].replace('/','.')
def ty(d):
    n=0
    while d[0]=='[': d=d[1:]; n+=1
    return ({'V':'void','Z':'boolean','B':'byte','S':'short','C':'char','I':'int','J':'long','F':'float','D':'double'}.get(d) or j(d))+'[]'*n
def split(a):
    o=[];i=0
    while i<len(a):
        s=i
        while a[i]=='[': i+=1
        i=a.index(';',i)+1 if a[i]=='L' else i+1
        o.append(ty(a[s:i]))
    return o
out=[]
for c in sorted(miss):
    if 'annotation' in c.lower(): continue
    b=[]
    for n,s in sorted(miss[c]):
        if s[0]=='(':
            a,r=s[1:].split(')'); a=', '.join(split(a)); b.append(f'  <init>({a});' if n=='<init>' else f'  {ty(r)} {n}({a});')
        else: b.append(f'  {ty(s)} {n};')
    out.append(f'-keep class {j(c)} {{\n'+'\n'.join(b)+'\n}' if b else f'-keep class {j(c)}')
print('\n'.join(out))
print(len(app),len(full),len(miss),sum(map(len,miss.values())),file=sys.stderr)
