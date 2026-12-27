import json,re,sys,time,numpy as np,onnxruntime as ort,unicodedata
o=ort.SessionOptions();o.intra_op_num_threads=4
N='nawah/'
cfg=json.load(open(N+'config.json'));ID=cfg['id_to_token'];TOK={t:i for i,t in enumerate(ID)}
tj=json.load(open(N+'tokenizer_bpe1024.json'))
mer=tj['model'].get('merges');RANK={tuple(m if isinstance(m,list) else m.split(' ')):i for i,m in enumerate(mer)}
enc=ort.InferenceSession(N+'encoder.int8.onnx',o);dec=ort.InferenceSession(N+'decoder.onnx',o);joi=ort.InferenceSession(N+'joiner.onnx',o)
def melbank():
    n=128;nfft=512;lo,hi=20.,8000.
    m=lambda f:1127*np.log(1+f/700)
    ml,mh=m(lo),m(hi);d=(mh-ml)/(n+1);b=np.zeros((n,257))
    f=m(np.arange(256)*16000/nfft)
    for i in range(n):
        l=ml+i*d;c=l+d;r=c+d
        b[i,:256]=np.maximum(0,np.minimum((f-l)/d,(r-f)/d))
    return b.astype(np.float32)
MB=melbank();W=(0.5-0.5*np.cos(2*np.pi*np.arange(400)/399))**0.85
def fbank(x):
    x=x*32768.; n=(len(x)+80)//160
    idx=np.arange(n)[:,None]*160+80-200+np.arange(400)[None]
    L=len(x); idx=np.where(idx<0,-idx-1,idx); idx=np.where(idx>=L,2*L-1-idx,idx)
    f=x[idx]; f=f-f.mean(1,keepdims=True)
    g=f.copy(); g[:,1:]-=.97*f[:,:-1]; g[:,0]-=.97*f[:,0]
    s=np.abs(np.fft.rfft(g*W,512))**2
    return np.log(np.maximum(s@MB.T,1.1920929e-07)).astype(np.float32)
def bpe(word):
    s=list('▁'+word)
    s=[c if c in TOK else '<unk>' for c in s]
    while len(s)>1:
        r=[(RANK.get((s[i],s[i+1]),1e9),i) for i in range(len(s)-1)];b=min(r)
        if b[0]>=1e9:break
        i=b[1];s[i:i+2]=[s[i]+s[i+1]]
    return [TOK[t] for t in s]
def clean(t):
    t=unicodedata.normalize('NFKC',t).replace('ٱ','ا').replace('\u0670','')
    t=''.join(c for c in t if not unicodedata.combining(c) and c!='ـ')
    return [w for w in (re.sub(r'[^\w]','',w) for w in t.split()) if w]
def lsm(x): return x-np.log(np.exp(x-x.max(-1,keepdims=True)).sum(-1,keepdims=True))-x.max(-1,keepdims=True)
def encode(x,chunk=0):
    f=fbank(x); return enc.run(None,{enc.get_inputs()[0].name:f.T[None]})[0][0]
wn=None
def preds(ids):
    h=np.zeros((2,1,320),np.float32);c=h.copy();out=[]
    names=[i.name for i in dec.get_inputs()]
    for k in [0]+ids:
        p,h,c=dec.run(None,dict(zip(names,[np.array([[k]],np.int64),h,c])));out.append(p[0])
    return np.array(out)
import onnx
from onnx import numpy_helper
jm=onnx.load(N+'joiner.onnx');JW={i.name:numpy_helper.to_array(i) for i in jm.graph.initializer}
def greedy(E):
    names=[i.name for i in dec.get_inputs()];h=np.zeros((2,1,320),np.float32);c=h.copy()
    p,h,c=dec.run(None,dict(zip(names,[np.array([[0]],np.int64),h,c])));t=0;sym=0;out=[]
    jn=[i.name for i in joi.get_inputs()]
    while t<len(E):
        l=joi.run(None,dict(zip(jn,[E[t:t+1],p])))[0][0];k=int(l[:1024].argmax());d=int(l[1024:].argmax())
        if k==0:t+=max(d,1);sym=0;continue
        out.append((k,t));p,h,c=dec.run(None,dict(zip(names,[np.array([[k]],np.int64),h,c])));sym+=1;t+=d
        if d==0 and sym>=10:t+=1;sym=0
    ws=[]
    for k,t in out:
        s=ID[k]
        if s.startswith('▁') or not ws: ws.append([s.strip('▁'),t*.08])
        else: ws[-1][0]+=s
    return ws
def fold(w):
    w=re.sub('[أإآ]','ا',w);w=w.replace('ة','ه').replace('ى','ي').replace('ؤ','و').replace('ئ','ي').replace('ء','')
    w=re.sub(r'(.)\1+',r'\1',w)
    return w
def sim(a,b):
    if a==b:return 1.
    la,lb=len(a),len(b)
    if not la or not lb or abs(la-lb)>2:return 0.
    p=list(range(lb+1))
    for i in range(la):
        q=[i+1]
        for j in range(lb): q.append(min(p[j+1]+1,q[j]+1,p[j]+(a[i]!=b[j])))
        p=q
    return 1-p[lb]/max(la,lb)
def value(a,b):
    s=sim(a,b)
    return (s-.55)/.45*min(len(a),5)/3 if s>.6 else 0.
def match(L,H):
    """monotone matching, runs preferred"""
    n,m=len(L),len(H);S=np.zeros((n+1,m+1));back=np.zeros((n+1,m+1),np.int8);R=np.zeros((n+1,m+1),bool)
    V=[[value(a,b) for b in H] for a in L]
    for i in range(1,n+1):
        for j in range(1,m+1):
            b=S[i-1,j];k=1
            if S[i,j-1]>b:b=S[i,j-1];k=2
            v=V[i-1][j-1]
            if v>0:
                near=R[i-1,j-1] or (i>1 and R[i-2,j-1]) or (j>1 and R[i-1,j-2])
                s=S[i-1,j-1]+v*(1. if near else .6)
                if s>b:b=s;k=3;R[i,j]=True
            S[i,j]=b;back[i,j]=k
    i,j=n,m;o={}
    while i and j:
        k=back[i,j]
        if k==3:o[i-1]=j-1;i-=1;j-=1
        elif k==1:i-=1
        else:j-=1
    return o
def forced(E,ids):
    """best start frame of every token inside E, transducer with durations. ids -> frames, mean score"""
    P=preds(ids);T,U=len(E),len(ids)
    X=np.tanh(E[:,None]+P[None])@JW['o.weight'].T+JW['o.bias']
    lab=lsm(X[...,:1024]);dur=lsm(X[...,1024:])
    INF=-1e9;S=np.full((T+1,U+1),INF);B=np.zeros((T+1,U+1),np.int32);S[0,0]=0
    for t in range(T):
        for u in range(U+1):
            s=S[t,u]
            if s<=INF/2:continue
            for d in range(1,5):
                n=min(t+d,T);v=s+lab[t,u,0]+dur[t,u,d]
                if v>S[n,u]:S[n,u]=v;B[n,u]=t*10+0
            if u<U:
                for d in range(0,5):
                    n=min(t+d,T);v=s+lab[t,u,ids[u]]+dur[t,u,d]
                    if v>S[n,u+1]:S[n,u+1]=v;B[n,u+1]=t*10+1
    t,u=T,U;at=[0]*U;sc=[0]*U
    while (t or u):
        b=B[t,u];pt=b//10
        if b%10: at[u-1]=pt;sc[u-1]=lab[pt,u-1,ids[u-1]];u-=1
        t=pt
        if t==0 and u==0:break
    return at,sc
def encodeAll(x,win=30,edge=3):
    out=[];step=win-2*edge;n=len(x)/16000;s=0
    if n<=win:return encode(x)
    while True:
        a=max(0,s-edge);b=min(n,s+step+edge);e=encode(x[int(a*16000):int(b*16000)])
        k0=round((s-a)/.08);k1=len(e) if b>=n else round((s+step-a)/.08)
        out.append(e[k0:k1]);s+=step
        if b>=n:break
    return np.concatenate(out)
def follow(E,lines):
    """lines: list of list of words -> (times per word or None, matched share)"""
    H=greedy(E);H=[(fold(w),t) for w,t in H];H=[h for h in H if h[0]]
    W=[(i,w) for i,l in enumerate(lines) for w in l];F=[fold(w) for _,w in W]
    m=match(F,[h[0] for h in H])
    T=[None]*len(W)
    for i,j in m.items():T[i]=H[j][1]
    direct=len(m)/max(1,len(W))
    # gaps
    i=0;f=0
    while i<len(W):
        if T[i] is not None:i+=1;continue
        k=i
        while k<len(W) and T[k] is None:k+=1
        a=0. if i==0 else T[i-1];b=len(E)*.08 if k==len(W) else T[k]
        # the neighbours are forced too, so the borders sit well
        words=[w for _,w in W[max(0,i-1):min(len(W),k+1)]]
        need=(k-i)*.18
        if b-a<=25 and b-a>=need:
            fa=int(a/.08);fb=min(len(E),int(b/.08)+4)
            ids=[];own=[]
            for q,w in enumerate(words):
                z=bpe(w);ids+=z;own+=[q]*len(z)
            if len(ids)<(fb-fa)*2:
                at,sc=forced(E[fa:fb],ids)
                off=max(0,i-1)
                for q in range(len(words)):
                    g=off+q
                    if T[g] is None:
                        ii=[z for z in range(len(ids)) if own[z]==q]
                        T[g]=(fa+at[ii[0]])*.08;f+=1
        i=k
    return T,W,direct,H
