"""Independent post-check. Align original RGB frames, test short and long overlaps."""
from scan import *
from model import coords
from validate import load_clip,shade
from collections import deque
from motion import jobs
CACHE=Path('static_audit')
ROOTS=[Path(s) for s in 'out holdout extra testset expand extend library work'.split()]
def align(frames,M,axis,curve,gain):
 # Pull each exposure to integer coordinates on the common canvas.
 _,_,inv=coords(M,axis)
 for i,(frame,pos) in enumerate(zip(frames,curve.max()-curve)):
  n=round(pos);d=n-pos
  if gain is not None:frame=shade(frame,1/gain)
  if np.array_equal(M,np.eye(20,2)):
   # Exact translation.
   mat=np.float32([[1,0,d*(1-axis)],[0,1,d*axis]])
   im=cv.warpAffine(frame,mat,(960,540),flags=cv.INTER_CUBIC|cv.WARP_INVERSE_MAP,borderMode=cv.BORDER_REPLICATE)
   mask=np.zeros((540,960),'u1');mask[4:-4,4:-4]=255
  else:
   x,y=[f(np.arange(540)+axis*d,np.arange(960)+(1-axis)*d).astype('f') for f in inv]
   im=cv.remap(frame,x,y,cv.INTER_CUBIC,borderMode=cv.BORDER_REPLICATE)
   mask=cv.inRange(x,4,955)&cv.inRange(y,4,535)
  im=cv.GaussianBlur(im,(5,5),.85)
  # Luma and colour. Max channel change catches equal-luma changes.
  spread=cv.subtract(cv.dilate(im,None),cv.erode(im,None))
  yield i,n,im,mask,spread
def audit(frames,M,axis,curve,gain=None):
 if len(curve)!=len(frames) or len(frames)<19 or not np.isfinite(curve).all():raise ValueError('unaligned samples')
 history=deque(maxlen=12)
 worst=[0.,0.,0.];peak=None;checks=0
 for current in align(frames,M,axis,curve,gain):
  i,n,im,mask,spread=current
  for lag in (1,5,12):
   if lag>len(history):continue
   j,o,ref,valid,prev=history[-lag]
   delta=o-n
   def region(d):
    a=slice(max(0,d),None if d>=0 else d)
    return (a,slice(None)) if axis else (slice(None),a)
   a=region(delta);b=region(-delta)
   ok=mask[a]&valid[b]
   if ok.size==0 or cv.countNonZero(ok)<120000:raise ValueError('coverage')
   raw=cv.absdiff(im[a],ref[b])
   allowance=cv.addWeighted(spread[a],.095,prev[b],.095,1.5)
   r,g,bl=cv.split(cv.subtract(raw,allowance))
   diff=cv.max(cv.max(r,g),bl)&ok
   for k,size in enumerate((4,8,24)):
    sums=cv.boxFilter(diff,cv.CV_32S,(size,size),normalize=False,borderType=cv.BORDER_CONSTANT)
    _,mx,_,pt=cv.minMaxLoc(sums);err=mx/(size*size)
    if err>worst[k]:
     worst[k]=err
     if k==1:peak=[int(j),int(i),pt[0]+max(n,o)*(1-axis),pt[1]+max(n,o)*axis]
   checks+=1
  history.append(current)
 return dict(peak=peak,maxima=worst,checks=checks,frames=len(curve))
def still(result):
 vals=result['maxima']
 return len(vals)==3 and result['checks']==3*result['frames']-18 and result['frames']>=19 and all(0<=v<t for v,t in zip(vals,(13,6,3.5)))
def check(job):
 b,row,s,m=job
 out=CACHE/(b.name+'.json')
 if out.exists():return read(out)
 frames=load_clip(row,s,True)
 with np.load(b/'motion.npz') as z:
  result=audit(frames,z['M'],m['axis'],z['curve'],z['gain'] if z['gain'].size else None)
 save(out,result)
 print(b.name,result['frames'],result['maxima'],still(result),flush=True)
 return result
def run(roots):
 from detect import inspect
 from motion import extract
 from ranker import predict
 for d in roots:
  for job in jobs(d):
   b,row,s,m=job
   if not (b/'priority.json').exists():
    extract(job);inspect(job);save(b/'priority.json',predict(b,m))
   r=read(b/'priority.json')
   if r['risk']>=35 and r['reason'] in ('priority','foreground','crowd'):check(job)
if __name__=='__main__':
 if 'watch' in sys.argv:
  run(ROOTS[:6])
  while True:
   end='FINISH' in Path('library.log').read_text('utf-8-sig')
   run([Path('library')])
   if end:break
   time.sleep(8)
 else:run(ROOTS)
