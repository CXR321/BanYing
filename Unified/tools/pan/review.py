from scan import *
from collections import Counter
win=cv.createHanningWindow((480,270),cv.CV_32F)
def mat(x,y,k,l,w,h):
 return np.float32([[1+k,-l,x-k*w/2+l*h/2],[l,1+k,y-l*w/2-k*h/2]])
def measure(a,b):
 # grayscale, 1/4 resolution. Independent phase and feature checks.
 (px,py),resp=cv.phaseCorrelate(a.astype('f'),b.astype('f'),win)
 if not (.15<resp and 1.1<np.hypot(px,py)<10):return None
 u=cv.goodFeaturesToTrack(a,400,.007,7,blockSize=5)
 if u is None or len(u)<28:return None
 v,ok,err=cv.calcOpticalFlowPyrLK(a,b,u,u+np.float32([px,py]),winSize=(17,17),maxLevel=1,flags=cv.OPTFLOW_USE_INITIAL_FLOW)
 ok=ok.ravel().astype(bool)&(v[:,0,0]>5)&(v[:,0,0]<475)&(v[:,0,1]>5)&(v[:,0,1]<265)
 u=u[ok].reshape(-1,2);v=v[ok].reshape(-1,2)
 if len(u)<26:return None
 m,good=cv.estimateAffinePartial2D(u,v,method=cv.RANSAC,ransacReprojThreshold=.48,refineIters=8)
 if m is None:return None
 x,y=m@np.array([240,135,1])-[240,135]
 k,l=m[0,0]-1,m[1,0]
 # reject if matches only occur in one corner / on one moving object
 pts=u[good.ravel()>0];cov=cv.contourArea(cv.convexHull(pts))/(480*270)
 bb=cv.warpAffine(b,m,(480,270),flags=cv.INTER_LINEAR|cv.WARP_INVERSE_MAP)
 def smooth(f):return cv.GaussianBlur(f,(5,5),.85)[15:-15,16:-16]
 A,B,T=map(smooth,[a,b,bb])
 raw=cv.absdiff(A,B);diff=cv.absdiff(A,T)
 blocks=lambda z:z.reshape(15,16,28,16).mean(axis=(1,3))
 outlier=(blocks(diff)-.16*blocks(raw)).max()
 return [x*4,y*4,k*1000,l*1000,resp,np.hypot(x-px,y-py),cov,good.mean(),raw.mean(),diff.mean(),outlier,blocks(diff).max()]

def verdict(q,axis):
 x,y,k,rot,phase,err,cov,support,raw,aligned,local,worst=q
 speed=np.hypot(x,y)
 if not (5.5<speed<31 and abs(q[1-axis])<min(1.25,.06*speed)):return 'axis'
 if abs(k)>=1.3 or abs(rot)>=.24:return 'zoom'
 if phase<.86 or err>.32:return 'phase'
 if cov<.35 or support<.92:return 'coverage'
 if aligned>=raw*.185 or local>1.6 or worst>6:return 'foreground'
 return ''
def review(p,v,span):
 x,y,k=span
 k=int(k)
 if y-x>15:return dict(reason='length')
 lo=max(x-.42,0)
 a,ts=decode(p,v,lo,y-lo+.42,480,times=True)
 metrics=[];reasons=[]
 for l,r,dt in zip(a,a[1:],np.diff(ts)):
  q=measure(l,r)
  reason='cadence' if abs(dt-1/v['fps'])>.0015 else ('texture' if q is None else verdict(q,k))
  reasons.append(reason);metrics.append(q or [0.]*12)
 metrics=np.array(metrics)
 result=[];fail=Counter(filter(bool,reasons))
 for b,e in np.flatnonzero(np.diff(np.r_[0,[not r for r in reasons],0])).reshape(-1,2):
  if e-b<19:continue
  m=metrics[b:e]
  if np.linalg.norm(np.diff(m[:,:2],axis=0),axis=1).max()>.96:fail['jerk']+=e-b;continue
  if np.ptp(ts[b:e+1]-np.arange(e-b+1)/v['fps'])>.003:fail['cadence']+=e-b;continue
  if np.abs(m[:,k]).sum()<138:fail['length']+=e-b;continue
  result.append(dict(start=round(float(ts[b]),5),end=round(float(ts[e]),5),step=m[:,k].round(5).tolist(),axis=k,ratio=round(float(np.mean(m[:,9]/m[:,8])),4)))
 return dict(reason='check' if result else (fail.most_common(1)[0][0] if fail else 'length'),passes=result)
def work(file):
 out=ROOT/'reviews'/file.name
 if out.exists():return
 row=read(file);p=Path(row['file']);v=row['stream'];items=[]
 if key(p)!=row['id']:raise ValueError('source changed')
 for span in row['candidates']:
  try:items.append(dict(span=span,**review(p,v,span)))
  except Exception as exc:items.append(dict(span=span,reason='error',error=str(exc)))
 save(out,items)
 print(p.name[:31],len(items),sum(len(m.get('passes',[])) for m in items),flush=True)
if __name__=='__main__':
 ap=argparse.ArgumentParser()
 ap.add_argument('--jobs',default=2,type=int)
 ap.add_argument('--follow',action='store_true')
 args=ap.parse_args()
 while True:
  todo=[p for p in (ROOT/'scans').glob('*.json') if not (ROOT/'reviews'/p.name).exists()]
  with ThreadPoolExecutor(max_workers=min(4,args.jobs)) as pool:list(pool.map(work,todo))
  if not args.follow or (ROOT/'done').exists() and not todo:break
  time.sleep(2)
