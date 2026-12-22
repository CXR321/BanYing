"""Optional weak-change veto. No rendering or film modification."""
from stillness import *
VERSION=4
def maps(M,k):
 if np.array_equal(M,np.eye(20,2)):return None
 u,v,inv=coords(M,k)
 # Approximate inverse spline maps at one-pixel resolution.
 xx,yy=[fn(np.arange(-70,610),np.arange(-70,1030)).astype('f') for fn in inv]
 return u+70,v+70,xx,yy
def predict(frame,t,axis,geom):
 if geom is None:
  A=np.float32([[1,0,t*(1-axis)],[0,1,t*axis]])
  return cv.warpAffine(frame,A,(960,540),flags=cv.INTER_CUBIC|cv.WARP_INVERSE_MAP,borderMode=cv.BORDER_REPLICATE)
 u,v,X,Y=geom
 x=u+float(t*(1-axis));y=v+float(t*axis)
 xx=cv.remap(X,x,y,cv.INTER_LINEAR,borderMode=cv.BORDER_REPLICATE)
 yy=cv.remap(Y,x,y,cv.INTER_LINEAR,borderMode=cv.BORDER_REPLICATE)
 return cv.remap(frame,xx,yy,cv.INTER_CUBIC,borderMode=cv.BORDER_REPLICATE)
def residual(z,a,b):
 # Evidence only when the target lies beyond both neighbours.
 low=cv.min(a,b);high=cv.max(a,b)
 diff=cv.max(cv.subtract(z,high),cv.subtract(low,z))
 ref=cv.addWeighted(a,.5,b,.5,0.)
 edge=cv.subtract(cv.dilate(ref,None),cv.erode(ref,None))
 excess=cv.subtract(diff,cv.addWeighted(edge,.085,cv.absdiff(a,b),.08,0))
 h,j,k=cv.split(excess)
 return cv.addWeighted(cv.min(cv.max(h,j),cv.max(cv.min(h,j),k)),.55,cv.max(cv.max(h,j),k),.45,0)
def heat(d):
 # Contrast against a local noise floor, after limiting isolated outliers.
 d=cv.min(d,16).astype('f')
 r=(cv.boxFilter(d,-1,(15,15),normalize=False)-cv.boxFilter(d,-1,(7,7),normalize=False))/176
 vals=cv.max(cv.blur(d,(5,3)),cv.blur(d,(3,5)))
 return vals-2*r
def peak(z,a,b):
 h=heat(residual(z,a,b))
 _,v,_,(x,y)=cv.minMaxLoc(h[5:-5,5:-5])
 return float(v),x+5,y+5
def prepared(frames,M,k,c,gain,lag=1):
 if len(c)!=len(frames) or len(c)<19 or not np.isfinite(c).all():raise ValueError('trajectory')
 geom=maps(M,k)
 if gain is not None:frames=[shade(a,1/gain) for a in frames]
 for i,z in enumerate(frames):
  j=i-lag if i>=lag else i+lag+1
  l=i+lag if i+lag<len(c) else i-lag-1
  ds=[c[p]-c[i] for p in (j,l)]
  a,b=[predict(frames[p],t,k,geom) for p,t in zip((j,l),ds)]
  m=5 if geom is None else 11
  v=max(0,int(np.ceil(-min(ds))))+m;w=max(0,int(np.ceil(max(ds))))+m
  sl=(slice(v,-w),slice(m,-m)) if k else (slice(m,-m),slice(v,-w))
  yield i,z,a,b,sl
def raw(job):
 b,row,s,m=job
 frames=load_clip(row,s,True)
 with np.load(b/'motion.npz') as z:
  return frames,z['M'],m['axis'],z['curve'],z['gain'] if z['gain'].size else None
def patch(frame,delta,k,geom,x,y,R):
 # Work on candidate regions only. Validate coordinates in the source image.
 if geom is None:
  a,b=np.meshgrid(np.arange(x-R,x+R+1,dtype='f'),np.arange(y-R,y+R+1,dtype='f'))
  a+=float(delta*(1-k));b+=float(delta*k)
 else:
  u,v,X,Y=geom
  sl=np.s_[y-R:y+R+1,x-R:x+R+1]
  a=u[sl]+float(delta*(1-k));b=v[sl]+float(delta*k)
  a,b=[cv.remap(field,a,b,cv.INTER_LINEAR,borderMode=cv.BORDER_REPLICATE) for field in (X,Y)]
 if a.min()<2 or b.min()<2 or a.max()>957 or b.max()>537:return None
 return cv.remap(frame,a,b,cv.INTER_CUBIC)
def confirm(frames,k,c,gain,geom,i,z,x,y,lag):
 R=min(13,x,y,959-x,539-y)
 if R<7:return 0.
 src=z[y-R:y+R+1,x-R:x+R+1]
 history=[]
 for j in range(max(0,i-5-lag),min(len(c),i+6+lag)):
  if abs(j-i)<lag:continue
  d=c[j]-c[i]
  ref=patch(frames[j],d,k,geom,x,y,R)
  if ref is None:continue
  history.append(ref)

 if len(history)<4:return 0.
 stack=np.stack(history)
 lo,hi=np.partition(stack,[1,len(stack)-2],axis=0)[[1,-2]]
 d=residual(src,lo,hi)
 return float(heat(d)[R-2:R+3,R-2:R+3].max())
def refine(args):
 f,M,k,c,gain=args
 if gain is not None:f=[shade(t,1/gain) for t in f]
 return f,k,c,None,maps(M,k)
def scan_frame(ref,i,z,a,b,sl,lag=1):
 h=heat(residual(z[sl],a[sl],b[sl]))
 h[:5]=0;h[-5:]=0;h[:,:5]=0;h[:,-5:]=0
 top=(0.,0,0)
 for _ in range(12):
  _,v,_,(xx,yy)=cv.minMaxLoc(h)
  if v<4.0 or top[0]>=v:break
  x=xx+sl[1].start;y=yy+sl[0].start
  q=confirm(*ref,i,z,x,y,lag)
  top=max(top,(min(v,q),x,y))
  h[yy-5:yy+6,xx-5:xx+6]=0
 return top
def events(args,ref=None):
 if ref is None:ref=refine(args)
 n=len(args[0])
 prev=None
 for lag in (1,4):
  for i,z,a,b,sl in prepared(*args,lag=lag):
   if lag>1 and (i<lag or i>=n-lag):continue
   v,x,y=scan_frame(ref,i,z,a,b,sl,lag)
   limit=8.5+float(i in (0,n-1))
   if lag==4:
    # A held drawing must persist through consecutive neighbouring exposures
    # and follow the same canvas coordinates, not just score twice.
    pt=np.array([x,y],float)
    if ref[-1] is not None:pt=np.array([field[y,x]-70 for field in ref[-1][:2]])
    pt[args[2]]-=args[3][i]
    before=prev;prev=(pt,v)
    if not before or np.linalg.norm(pt-before[0])>3:continue
    v=min(v,before[1])
   yield [round(v-limit,4),round(v,4),i,x,y,lag,limit]
def inspect_clip(args):
 scores=sorted(events(args),reverse=True)
 return dict(frames=len(args[0]),flag=scores[0][0]>=0,peaks=scores[:4])
def secondary(job):
 """Cache by source, fitted geometry and implementation. Fail closed on stale input."""
 b,row,_,m=job
 if key(Path(row['file']))!=row['id']:raise ValueError('Source changed: rescan')
 sig=hashlib.sha256(Path(__file__).read_bytes()+(b/'motion.npz').read_bytes()).hexdigest()
 p=Path('weak_audit')/(b.name+'.json')
 if p.exists():
  obj=read(p)
  if obj.get('signature')==sig and obj.get('frames')==m['blind']*2+1:return obj
 result=inspect_clip(raw(job))
 result.update(signature=sig,version=VERSION)
 save(p,result)
 return result
