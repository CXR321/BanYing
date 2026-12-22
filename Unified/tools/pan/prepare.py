"""BanYing offline canvas builder. Run from its own working directory with local weights."""
from micro import *
import review,validate,stillness
from scipy.interpolate import PchipInterpolator
DEST=Path(os.getenv('PAN_CACHE',str(Path(os.getenv('LOCALAPPDATA',Path.home()))/'BanYingPan')))
def identity(p):
 with p.open('rb') as f:return hashlib.sha256(str(p.stat().st_size).encode()+b':'+f.read(65536)).hexdigest()
def export(job,kind,folder):
 b,row,s,m=job;p=Path(row['file'])
 assert key(p)==row['id'] and row['stream']['width']==1920
 k=m['axis']
 with np.load(b/'motion.npz') as z:M=z['M'];c=z['curve'];g=z['gain']
 u,v,inv=coords(M,k)
 offset=c.max()-c
 span=int(np.ceil(offset.max()))
 if span>1800:raise ValueError('Texture too large')
 H,W=2*(668+k*span),2*(1088+(1-k)*span)
 out=np.zeros((H,W,3),'f');weight=np.zeros((H,W),'f')
 # Keep native 1080p detail. The calibration is expressed in 960-wide pixel centres.
 yy=(np.arange(1336)+.5)/2-64.5;xx=(np.arange(2176)+.5)/2-64.5
 start=m['start'];fps=m['fps'];lo=max(0,start-.21)
 cmd=[FF,'-v','error','-nostdin','-threads','3','-ss',str(lo),'-i',str(p),'-map','0:v:0','-frames:v',str(len(c)+16),'-fps_mode','passthrough','-pix_fmt','bgr24','-f','rawvideo','-']
 # Read timestamps separately using the same decoder. Match exact first exposure.
 a,times=decode(p,row['stream'],lo,m['end']-lo+.16,960,False,True)
 skip=int(np.argmin(abs(times-start)))
 if len(times)<skip+len(c) or abs(times[skip:skip+len(c)]-start-np.arange(len(c))/fps).max()>.0035:raise ValueError('Timing')
 cmd[cmd.index('-frames:v')+1]=str(skip+len(c))
 with sp.Popen(cmd,stdout=sp.PIPE) as proc:
  try:
   for i in range(-skip,len(c)):
    frame=np.frombuffer(proc.stdout.read(1920*1080*3),'u1').reshape(1080,1920,3)
    if i<0:continue
    at=round(2*offset[i]);d=at/2-offset[i]
    if m['model']=='linear':
     block=cv.warpAffine(frame,np.float32([[1,0,2*d*(1-k)-128],[0,1,2*d*k-128]]),(2176,1336),flags=cv.INTER_CUBIC|cv.WARP_INVERSE_MAP,borderMode=cv.BORDER_REPLICATE)
     y=yy[:,None]+d*k;x=xx[None,:]+d*(1-k)
    else:
     x,y=[fn(yy+d*k,xx+d*(1-k)).astype('f') for fn in inv]
     block=cv.remap(frame,2*x+.5,2*y+.5,cv.INTER_CUBIC,borderMode=cv.BORDER_REPLICATE)
    w=np.clip((np.minimum(np.minimum(x,959-x),np.minimum(y,539-y))+2)/86,0,1).astype('f')
    sl=np.s_[k*at:k*at+1336,(1-k)*at:(1-k)*at+2176]
    out[sl]+=block*w[:,:,None];weight[sl]+=w
  finally:
   proc.stdout.close()
  if proc.wait():raise RuntimeError('ffmpeg')
 image=np.rint(out/np.maximum(weight[:,:,None],1e-6)).clip(0,255).astype('u1')
 # Validate visible coverage along the trajectory before publishing.
 path=PchipInterpolator(np.arange(len(c)),offset)(np.arange(3*len(c)-2)/3)
 for t in path:
  if cv.remap(weight,2*u+float(128.5+2*t*(1-k)),2*v+float(128.5+2*t*k),cv.INTER_LINEAR).min()<=0:raise ValueError('coverage')
 ok,buf=cv.imencode('.png',image,[cv.IMWRITE_PNG_COMPRESSION,2])
 if not ok or len(buf)>15000000:raise ValueError('PNG size')
 name=hashlib.sha256(buf).hexdigest()
 tmp=folder/(name+'.tmp');tmp.write_bytes(buf);tmp.replace(folder/(name+'.png'))
 import base64
 gain=base64.b64encode(np.rint(cv.resize(g,(240,135))*255).astype('u1')).decode() if g.size else ''
 print('ready',b.name,kind,len(buf),flush=True)
 return dict(start=start*1000,end=m['end']*1000,axis=int(k),person=kind=='people',fps=fps,offset=path.tolist(),matrix=M.ravel().tolist(),sha=name,gain=gain)
def publish(items):
 from itertools import groupby
 for file,items in groupby(sorted(items,key=lambda item:item[0][1]['file']),lambda item:item[0][1]['file']):
  p=Path(file);dest=DEST/identity(p);dest.mkdir(parents=True,exist_ok=True)
  shots=[]
  for job,kind in items:
   if job[1]['stream']['width']!=1920:continue
   shots.append(export(job,kind,dest))
  if shots:
   index=dest/'index.json'
   if index.exists():
    previous=read(index)
    if previous['version']!=1:raise ValueError('Unknown canvas version')
    shots.extend([s for s in previous['shots'] if not any(s['start']<new['end'] and new['start']<s['end'] for new in shots)])
   save(index,dict(version=1,shots=sorted(shots,key=lambda s:s['start'])))
   print(dest,flush=True)
def selected(job,kind):
 b,row,s,m=job
 r=read(b/'priority.json')
 if r['risk']<35 or r['reason'] not in ('priority','foreground','crowd'):return False
 a=check(job)
 if kind=='scenery':return r['reason']=='priority' and a['maxima'][0]<13
 return kind=='people' and still(a) and not secondary(job)['flag']
if __name__=='__main__':
 ap=argparse.ArgumentParser()
 ap.add_argument('files',nargs='*',type=Path)
 ap.add_argument('--start',default=0,type=int);ap.add_argument('--seconds',default=0,type=int)
 ap.add_argument('--review',type=Path,help='Existing reviewed CastReview.json')
 ap.add_argument('--approve',nargs=2,action='append',metavar=('UID','scenery/people'))
 args=ap.parse_args()
 if args.review:
  data=read(args.review);approved={t['uid']:t['status'] for t in data['shots'] if t['ready']}
  roots=[args.review.resolve().parent/s['root'] for s in data['stats']]
 else:
  for p in args.files:
   f=process((str(p.resolve()),args.start,args.seconds))
   if not f:raise ValueError(p)
   review.work(f)
  for j in validate.enumerate_shots():validate.evaluate(j)
  stillness.run([ROOT]);roots=[ROOT]
  approved=read((ROOT/'approved.json')) if (ROOT/'approved.json').exists() else {}
  for uid,kind in args.approve or []:
   if kind not in ['scenery','people']:raise ValueError(kind)
   approved[uid]=kind
  save((ROOT/'approved.json'),approved)
 todo=[]
 for d in roots:
  for job in jobs(d):
   b=job[0]
   if b.name in approved and selected(job,approved[b.name]):todo.append((job,approved[b.name]))
   elif args.files and read(b/'priority.json')['risk']>=35:print('Review',b/'grid.jpg')
 publish(todo)
