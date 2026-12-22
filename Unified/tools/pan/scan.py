"""PanLab: offline review only; never modifies sources or authorizes playback."""
import os,sys,json,shutil,hashlib,subprocess as sp,re,time,argparse
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import numpy as np
import cv2 as cv
cv.setNumThreads(1)
FF=os.getenv('PAN_FFMPEG') or shutil.which('ffmpeg') or 'ffmpeg'
PROBE=str(Path(FF).with_name('ffprobe'+Path(FF).suffix))
ROOT=Path(os.getenv('PAN_OUTPUT','out'))
def save(p,x):
 p.parent.mkdir(parents=True,exist_ok=True)
 q=p.with_suffix('.tmp')
 q.write_text(json.dumps(x,ensure_ascii=False,indent=1,default=float),encoding='utf8')
 q.replace(p)
def read(p):return json.loads(p.read_text('utf-8-sig'))
def key(p):
 s=p.stat()
 return hashlib.sha256(f'{p.resolve()} {s.st_size} {s.st_mtime_ns}'.encode()).hexdigest()[:14]
def info(p):
 raw=sp.check_output([PROBE,'-loglevel','error','-select_streams','v:0','-show_entries','stream=width,height,codec_name,pix_fmt,color_transfer,avg_frame_rate:format=duration','-of','json',str(p)],timeout=20,stderr=sp.DEVNULL)
 d=json.loads(raw);v=d['streams'][0]
 a,b=map(int,v['avg_frame_rate'].split('/'))
 return dict(v,fps=a/b,seconds=float(d['format']['duration']))
def decode(p,v,lo,d,w=256,rgb=False,times=False):
 h=w*9//16
 code=v['codec_name']
 gpu=code in ['hevc','h264','av1','vp9'] and not(code=='h264' and '10' in v['pix_fmt']) and not os.getenv('PAN_CPU')
 for hw in ([True,False] if gpu else [False]):
  extra=['-c:v',code+'_cuvid','-resize',f'{w}x{h}'] if hw and not times else (['-c:v',code+'_cuvid'] if hw else [])
  fmt='bgr24' if rgb else 'gray'
  vf=f'scale={w}:{h}:flags='+('area' if times else 'fast_bilinear')+',format='+fmt+(',showinfo' if times else '')
  cmd=[FF,'-nostdin','-v','info' if times else 'error','-threads','3','-filter_threads','2','-ss',str(lo),*extra,'-i',str(p),'-t',str(d),'-map','0:v:0','-vf',vf,'-fps_mode','passthrough','-f','rawvideo','-']
  r=sp.run(cmd,capture_output=True,timeout=max(35,d*2))
  if r.returncode or not r.stdout:
   if hw:continue
   raise ValueError(r.stderr[-360:].decode(errors='replace'))
  a=np.frombuffer(r.stdout,'u1').reshape((-1,h,w,3) if rgb else (-1,h,w))
  if not times:return a
  ts=np.array([float(x) for x in re.findall(rb'Parsed_showinfo[^\r\n]*?pts_time:\s*([0-9.-]+)',r.stderr)])[:len(a)]+lo
  if len(a)!=len(ts):raise ValueError('incomplete timestamps')
  return a,ts
WIN=cv.createHanningWindow((256,144),cv.CV_32F)
def coarse(frames,lo,fps):
 a=frames[::3];groups=[];last=None;begin=0
 for i in range(len(a)):
  m=None
  if i<len(a)-1:
   (x,y),score=cv.phaseCorrelate(a[i].astype('f'),a[i+1].astype('f'),WIN)
   if score>.48 and 1.55<max(abs(x),abs(y))<15 and min(abs(x),abs(y))<.74:
    m=(int(abs(y)>abs(x)),np.sign(x if abs(x)>abs(y) else y))
  if m!=last:
   if last is not None and i-begin>=6:
    groups.append([round(lo+3*begin/fps,4),round(lo+3*i/fps,4),int(last[0])])
   begin=i;last=m
 return groups
def process(job):
 path,lo,length=job;p=Path(path)
 try:
  uid=key(p);file=ROOT/'scans'/f'{uid}_{lo}_{length}.json'
  if file.exists():return file
  v=info(p)
  row=dict(file=str(p),id=uid,stream=v,start=lo,requested=length,scanned=0,candidates=[])
  if abs(v['fps']-24)>.04 or v['width']*9!=v['height']*16 or v['width']<960 or v.get('color_transfer') in ['smpte2084','arib-std-b67']:
   row['skip']='format'
  else:
   end=min(v['seconds'],lo+length) if length else v['seconds']
   if end-lo<2:row['skip']='short'
   while lo<end-1:
    sec=min(48,end-lo)
    a=decode(p,v,lo,sec)
    if len(a)<(sec-.75)*v['fps']:raise ValueError('partial decode')
    for x,y,k in coarse(a,lo,v['fps']):
     g=row['candidates']
     if g and g[-1][2]==k and g[-1][1]>=x-.08:g[-1][1]=max(g[-1][1],y)
     else:g.append([x,y,k])
    row['scanned']+=min(sec,len(a)/v['fps'])
    if sec<48 or end-lo<=48:break
    row['scanned']-=1.5;lo+=46.5
    del a
  if uid!=key(p):raise ValueError('source changed')
  save(file,row)
  print(uid,round(row['scanned']),len(row['candidates']),p.name[:32],flush=True)
  return file
 except Exception as exc:
  print('ERROR',str(p),str(exc)[:300],flush=True)
def main():
 ap=argparse.ArgumentParser()
 ap.add_argument('videos',nargs='*',type=Path)
 ap.add_argument('--batch',type=Path)
 ap.add_argument('--start',type=float,default=0)
 ap.add_argument('--seconds',type=float,default=0)
 ap.add_argument('--jobs',type=int,default=2)
 args=ap.parse_args()
 jobs=read(args.batch) if args.batch else [[str(p.resolve()),args.start,args.seconds] for p in args.videos]
 if not jobs:ap.error('supply video paths or --batch')
 with ThreadPoolExecutor(max_workers=min(3,args.jobs)) as pool:list(pool.map(process,jobs))
if __name__=='__main__':main()
