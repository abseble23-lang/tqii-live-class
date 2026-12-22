"""Cut one long reading into its lines. cut(pcm16k, texts, words) -> [(start,end,score)] in seconds."""
import re,difflib,numpy as np
AR=re.compile(r'[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF\uFB50-\uFDF9\uFDFB-\uFDFF\uFE70-\uFEFF\u200d]+')
D={ord(a):b for a,b in {'ী':'ি','ূ':'ু','ষ':'স','শ':'স','ণ':'ন','ঙ':'ং','য':'জ','ঁ':'','়':''}.items()}
nz=lambda s:re.sub(r'[\s\W_ঃ্]|ঁ','',s.lower().replace('য়','য').translate(D))
R=16000
GI,GO,TX,DU=4,3,4,1
def segs(a,gap=.22):
    H=160;n=len(a)//H;db=10*np.log10((a[:n*H].reshape(n,H)**2).mean(1)+1e-10)
    lo=np.percentile(db,5);hi=np.percentile(db,97);on=db>min(max(lo+9,hi-34),hi-12)
    out=[];i=0
    while i<n:
        if on[i]:
            j=i
            while j<n and on[j]: j+=1
            if out and (i-out[-1][1])*.01<gap: out[-1][1]=j
            else: out.append([i,j])
            i=j
        else: i+=1
    return [(x*.01,y*.01) for x,y in out if (y-x)*.01>=.06]
def want(t):
    b=AR.sub('',t).strip();w=AR.findall(t); return len(b)/13+sum(.25+.14*len(x) for x in w)
def cut(a,texts,words):
    S=segs(a);m=len(S);n=len(texts)
    if m<n: return None
    W=[[] for _ in S]
    for s,e,t in words:
        c=(s+e)/2;k=min(range(m),key=lambda i:0 if S[i][0]-.15<=c<=S[i][1]+.15 else min(abs(c-S[i][0]),abs(c-S[i][1])));W[k].append(t)
    exp=np.array([want(t) for t in texts]);talk=sum(e-s for s,e in S);exp=exp*talk/exp.sum()
    N=[nz(AR.sub('',t)) for t in texts];cost=np.full((n+1,m+1),1e9);cost[0,0]=0;bk={}
    for i in range(n):
        for q in range(i,m):
            if cost[i,q]>=1e9: continue
            dur=0;h=''
            for r in range(q,min(m-(n-i-1),q+60)):
                dur+=S[r][1]-S[r][0];h+=nz(''.join(W[r]))
                c=DU*abs(np.log((dur+.15)/(exp[i]+.15)))
                if len(N[i])>=3:
                    x=difflib.SequenceMatcher(None,N[i],h,False);c+=TX*(1-x.ratio())
                if r>q: c+=GI*sum(max(0,S[k+1][0]-S[k][1]-.2) for k in range(q,r))      # a long pause inside one line is unlikely
                if r+1<m: c+=GO*max(0,.7-(S[r+1][0]-S[r][1]))                              # so is a very short one between lines
                if cost[i,q]+c<cost[i+1,r+1]: cost[i+1,r+1]=cost[i,q]+c;bk[i+1,r+1]=(q,c)
    if cost[n,m]>=1e9: return None
    out=[];r=m
    for i in range(n,0,-1):
        q,c=bk[i,r];out.append((S[q][0],S[r-1][1],round(float(c),2)));r=q
    return out[::-1]
