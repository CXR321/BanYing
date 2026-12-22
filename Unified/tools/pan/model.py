"""Track held-out features over multiple baselines and solve one map per shot."""
from scan import *
from scipy.interpolate import PchipInterpolator,RectBivariateSpline
from scipy.sparse import csr_matrix,hstack

class Reject(Exception):pass
def guard(ok,reason):
 if not ok:raise Reject(reason)

def tracks(frames):
 n=len(frames)
 estimates=[np.zeros(2)]
 win=cv.createHanningWindow((480,270),cv.CV_32F)
 small=[cv.resize(a,(480,270),interpolation=cv.INTER_AREA).astype('f') for a in frames]
 for a,b in zip(small,small[1:]):
  (x,y),r=cv.phaseCorrelate(a,b,win)
  guard(r>.25 and np.hypot(x,y)<20,'track')
  estimates.append(estimates[-1]+np.array([x,y])*2)
 out=[];points=[cv.goodFeaturesToTrack(a,360,.006,9,blockSize=5) for a in frames]
 for step in [1,4,8,12,18]:
  for i in range(0,n-step,1 if step==1 else 3):
   j=i+step
   a,b=frames[i],frames[j]
   p=points[i]
   if p is None:continue
   pred=p+(estimates[j]-estimates[i]).astype('f')
   take=((pred[:,0]>12)&(pred[:,0]<[948,528])).all(axis=1)
   p=p[take];pred=pred[take]
   if len(p)<16:continue
   opts=dict(winSize=(21,21),maxLevel=2,criteria=(3,18,.008),flags=cv.OPTFLOW_USE_INITIAL_FLOW)
   z,yes,e=cv.calcOpticalFlowPyrLK(a,b,p,pred,**opts)
   w,rev,_=cv.calcOpticalFlowPyrLK(b,a,z,p.copy(),**opts)
   keep=(yes[:,0]*rev[:,0]>0)&(np.linalg.norm((p-w)[:,0],axis=1)<.32)&(e[:,0]<9)
   if step==1:guard(keep.sum()>=30 and keep.mean()>.72,'track')
   if keep.sum()<12:continue
   out.append(np.column_stack([np.full(keep.sum(),i),np.full(keep.sum(),j),p[keep,0],z[keep,0]]))
 guard(len(out)>=n,'track')
 return np.vstack(out),np.array(estimates)/960

def phi(x):
 a,b=x[...,0],x[...,1]
 return np.stack([a**i*b**(n-i) for n in range(2,6) for i in range(n+1)],axis=-1)
def project(a,M):
 return a@M[:2]+phi(a)@M[2:]
def calibrate(frames,axis):
 t,init=tracks(frames)
 i,j=t[:,:2].astype(int).T
 n=len(frames)
 # Solve in vertical coordinates; the same fit handles sideways camera travel.
 order=[1-axis,axis]
 a=((t[:,2:4]-[479.5,269.5])/960)[:,order]
 b=((t[:,4:]-[479.5,269.5])/960)[:,order]
 train=np.arange(len(i))%3!=0
 test=~train
 R=csr_matrix((np.tile([1.,-1.],len(i)),(np.arange(len(i)).repeat(2),np.column_stack([i,j]).ravel())),shape=(len(i),n))[:,1:]
 D=np.diff(np.eye(n),n=2,axis=0)[:,1:]
 def solve(X,guess,reg,y):
  g=guess.copy()
  for cut in [2,.55,.2,.1,.08]:
   w=train/np.sqrt(1+(960*(y-X@g)/cut)**2)
   WX=X.multiply(w[:,None])
   g=np.linalg.solve((X.T@WX).toarray()+reg,X.T@(w*y)+reg@guess)
  return g
 def checks(M,path):
  err=project(b,M)-project(a,M)
  err[:,1]-=path[j]-path[i]
  e=np.linalg.norm(err,axis=1)*1920
  return [float(np.percentile(e[test&(j-i==1)],90)),float(np.percentile(e[test&(j-i>1)],90))]
 base=np.eye(20,2)
 path=np.r_[0,solve(R,init[1:,axis],3*D.T@D,a[:,1]-b[:,1])]
 q=checks(base,path)
 if max(q)<.78:return base,path,q,'linear'
 f=phi(b)-phi(a)
 X0=csr_matrix(np.column_stack([b[:,1]-a[:,1],f]))
 X1=hstack([csr_matrix(np.column_stack([b[:,0]-a[:,0],f])),R]).tocsr()
 err=np.array([.008]+[.006]*3+[.01]*4+[.024]*5+[.07]*6)
 gx=solve(X0,np.zeros(len(err)),np.diag(err**2),a[:,0]-b[:,0])
 reg=np.diag(np.r_[err**2,np.zeros(n-1)])
 reg[len(err):,len(err):]=3*D.T@D
 gy=solve(X1,np.r_[np.zeros(len(err)),path[1:]],reg,a[:,1]-b[:,1])
 M=np.vstack(([1,gy[0]],[gx[0],1],np.column_stack([gx[1:],gy[1:len(err)]])))
 path=np.r_[0,gy[len(err):]]
 return M,path,checks(M,path),'lens'

def coords(M,k):
 order=[1-k,k]
 def field(x):
  return project(x[...,order],M)[...,order]
 # Precompute projection and inverse on a regular grid; validate round trip.
 j,i=np.mgrid[-80:625:8,-80:1041:8]
 c=np.array([479.5,269.5])
 grid=np.stack([i,j],-1)
 p=(grid-c)/960
 f=field(p)
 guard(abs(f-p).max()<.078,'lens')
 u=p.copy()
 for _ in range(15):u+=p-field(u)
 guard(np.isfinite(u).all(),'lens')
 def build(v):
  return [RectBivariateSpline(j[:,0],i[0],q) for q in (v*960+c).transpose(2,0,1)]
 proj=build(f);inv=build(u)
 y,x=np.mgrid[:540,:960]
 a,b=[fn(y[:,0],x[0]).astype('f') for fn in proj]
 guard(min(a.min(),b.min())>-60 and a.max()<1019 and b.max()<599,'lens')
 err=max(abs(fn.ev(b[::6,::6],a[::6,::6])-ref[::6,::6]).max() for fn,ref in zip(inv,[x,y]))
 guard(err<.09,'lens')
 return a,b,inv

def canvas(frames,model,axis,curve,indices):
 a,b,inv=coords(model,axis)
 offsets=curve.max()-curve
 span=int(np.ceil(np.max(offsets)))
 guard(span<=3200,'length')
 shape=(540+128+axis*span,960+128+(1-axis)*span)
 rgb=frames[0].ndim==3
 out=np.zeros(shape+((3,) if rgb else ()),'f')
 weight=np.zeros(shape,'f')
 for idx,im in zip(indices,frames):
  pos=offsets[idx];at=round(pos);delta=at-pos
  x,y=[f(np.arange(-64,604)+axis*delta,np.arange(-64,1024)+(1-axis)*delta).astype('f') for f in inv]
  pixels=cv.remap(im,x,y,cv.INTER_CUBIC,borderMode=cv.BORDER_REPLICATE)
  margin=np.minimum(np.minimum(x,959-x),np.minimum(y,539-y))
  w=np.clip((margin+1.5)/86,0,1)
  u=axis*at;v=(1-axis)*at
  sl=np.s_[u:u+668,v:v+1088]
  out[sl]+=pixels*(w[:,:,None] if rgb else w)
  weight[sl]+=w
 wt=np.maximum(weight,.00001)
 out=np.rint(out/(wt[:,:,None] if rgb else wt)).clip(0,255).astype('u1')
 def render(pos):
  x=a+float(64+(1-axis)*pos);y=b+float(64+axis*pos)
  return cv.remap(out,x,y,cv.INTER_CUBIC)
 return out,render,offsets,weight,a,b
