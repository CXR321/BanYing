from model import *

def enumerate_shots():
 seen=set()
 for f in sorted((ROOT/'reviews').glob('*.json')):
  row=read(ROOT/'scans'/f.name)
  for m in read(f):
   for s in m.get('passes',[]):
    uid=row['id']+'_'+str(round(1000*s['start']))
    if uid not in seen:
     seen.add(uid);yield uid,row,s

def load_clip(row,s,rgb):
 p=Path(row['file'])
 guard(key(p)==row['id'],'changed')
 start=s['start'];lo=max(0,start-.21)
 frames,ts=decode(p,row['stream'],lo,s['end']-lo+.16,960,rgb,True)
 n=len(s['step'])//2*2+1
 i=np.argmin(abs(ts-start))
 guard(len(ts)>=i+n and np.max(abs(ts[i:i+n]-start-np.arange(n)/row['stream']['fps']))<.0035,'cadence')
 return frames[i:i+n]
def shade(frame,gain):
 if gain is None:return frame
 return ((frame.astype('f')+16)*(gain if frame.ndim==2 else gain[:,:,None])-16).round().clip(0,255).astype('u1')

def score(gray,axis,metrics):
 evens=gray[::2]
 mat,path,q,kind=calibrate(evens,axis)
 metrics.update(model=kind,near=q[0],far=q[1])
 guard(q[0]<1 and q[1]<1.25,'drift')
 interp=PchipInterpolator(np.arange(len(evens))*2,path*960)
 curve=interp(np.arange(len(gray)))
 speed=np.diff(curve)
 guard(np.min(abs(speed))>2.2 and np.abs(np.diff(speed)).max()<.55 and abs(curve[-1])>65,'jerk')
 image,draw,offsets,weight,u,v=canvas(evens,mat,axis,curve,range(0,len(gray),2))
 # Estimate bounded, screen-fixed edge darkening from even frames only.
 gain=None
 if kind=='lens' and len(evens)>=24:
  samples=[]
  for j in range(0,len(evens),max(1,len(evens)//32)):
   real=cv.GaussianBlur(evens[j].astype('f'),(11,11),2)
   pred=cv.GaussianBlur(draw(offsets[2*j]).astype('f'),(11,11),2)
   samples.append(cv.resize((real+16)/(pred+16),(240,135),interpolation=cv.INTER_AREA))
  # Only infer a shared screen-space change, never per-frame compensation.
  ratios=np.stack(samples)
  diff=np.clip(ratios-1,-.15,.15)
  mean=cv.GaussianBlur(np.mean(diff,axis=0),(13,3),2.5,sigmaY=.6)
  g=(1+np.minimum(mean,0)).clip(.90,1.)
  g[10:-10,10:-10]=1
  gain=cv.resize(cv.GaussianBlur(g.astype('f'),(3,3),.65),(960,540))
  metrics['shade']=float(gain.min())
 errors=[];local=[];held=[];lines=[];missing=0;fixed=[]
 for i in range(1,len(gray),2):
  pos=offsets[i]
  X=u+float(64+pos*(1-axis));Y=v+float(64+pos*axis)
  mask=cv.remap(weight,X,Y,cv.INTER_LINEAR)
  missing=max(missing,int((mask<.0001).sum()))
  target=gray[i];recovered=draw(pos)
  if gain is not None:recovered=shade(recovered,gain)
  def smooth(a):return cv.GaussianBlur(a,(5,5),.85)[6:-6,8:-8]
  r=smooth(target)
  err=cv.absdiff(smooth(recovered),r)
  base=cv.absdiff(smooth(gray[i-1]),r)
  def tiles(z):return z.reshape(33,16,59,16).mean((1,3))
  local.append(np.max(tiles(err)-.075*tiles(base)))
  held.append(base.mean());errors.append(err.mean())
  edges=cv.Canny(r,52,118)
  if cv.countNonZero(edges)>120:lines.append(float(err[edges>0].mean()))
  if i%6==1:
   # Persistent fixed contours are often hard subtitles or a stationary character.
   fixed.append(cv.Canny(target,55,120)>0)
 # Dense textures can have chance edge coincidences. Demand persistent
 # intensity too, across all held-out frames, including short clips.
 stable=np.ptp(gray[1::2],axis=0)<16
 lock=np.sum(np.logical_and.reduce(fixed)&stable) if len(fixed)>=3 else 0
 metrics.update(mae=np.mean(errors),hold=np.mean(held),ratio=float(np.mean(errors)/max(.001,np.mean(held))),worst=float(max(local)),missing=missing,edges=np.mean(lines) if lines else None,fixed=int(lock),blind=len(errors))
 guard(missing==0,'holes')
 guard(lock<32,'fixed')
 guard(max(local)<5.5,'local')
 guard(metrics['ratio']<.24 and max(errors)<2.15,'residual')
 guard(not lines or np.mean(lines)<4.5,'lines')
 return mat,curve,gain

def evaluate(job):
 uid,row,s=job
 folder=ROOT/'shots'/uid;out=folder/'result.json'
 if out.exists() and read(out).get('reason')!='error' and not os.getenv('PAN_RECHECK'):return
 folder.mkdir(exist_ok=True,parents=True)
 m=dict(uid=uid,name=Path(row['file']).name,start=s['start'],end=s['end'],axis=s['axis'],fps=row['stream']['fps'],reason='pending')
 try:
  gray=load_clip(row,s,False)
  m['end']=m['start']+(len(gray)-1)/m['fps']
  cv.imwrite(str(folder/'check.jpg'),np.hstack([cv.resize(im,(256,144),interpolation=cv.INTER_AREA) for im in (gray[0],gray[len(gray)//2],gray[-1])]))
  M,curve,gain=score(gray,s['axis'],m)
  np.savez(folder/'motion.npz',M=M,curve=curve,gain=gain if gain is not None else np.array([]))
  m['reason']='review'
 except Reject as ex:m['reason']=str(ex)
 except Exception as ex:
  m['reason']='error';m['error']=repr(ex)
 save(out,m)
 print(uid,m['reason'],m.get('error',''),flush=True)
if __name__=='__main__':
 with ThreadPoolExecutor(max_workers=3) as pool:list(pool.map(evaluate,enumerate_shots()))
