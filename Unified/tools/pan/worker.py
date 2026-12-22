"""One bounded scan per launch. Never overwrite a reviewed or previously emitted shot."""
import os,sys,tempfile

def classify(r,objects):
 # Weak face evidence or low scene confidence excludes scenery-only mode.
 if r['risk']<35 or r['reason'] not in ('priority','foreground','crowd'):return None
 def seen(label,score):
  return any(obj[4]>=score for frame in objects[label] for obj in frame)
 if r['reason']=='priority' and r['worst']>=2 and not seen('face',.18) and not seen('person',.60):
  return 'scenery'
 if r['reason']!='priority' or seen('face',.18) or seen('person',.16):return 'people'
 return None

from pathlib import Path
def run(video,block):
 import ctypes
 if os.name=='nt':
  ctypes.windll.kernel32.SetPriorityClass(ctypes.windll.kernel32.GetCurrentProcess(),0x40)
 os.environ['PAN_MODELS']=str(Path('clip').resolve())
 import prepare as pan
 from motion import jobs,extract
 from detect import inspect
 from ranker import predict
 import review,validate
 # Thirty-six seconds plus overlap. No approval files or shared scratch state.
 v=pan.info(video)
 if v['width']!=1920 or v['height']!=1080 or block>=v['seconds']:return
 base=pan.DEST/pan.identity(video)
 def covered(m):
  index=base/'index.json'
  return index.exists() and any(s['start']<1000*m['end'] and s['end']>1000*m['start'] for s in pan.read(index)['shots'])
 with tempfile.TemporaryDirectory(dir='.') as work:
  home=Path.cwd()
  try:
   os.chdir(work)
   lo=max(0,block-4)
   f=pan.process((str(video),lo,block+40-lo))
   if not f:raise RuntimeError('Scan failed')
   if pan.read(f).get('skip'):return
   review.work(f)
   rejected=set(pan.read(home/'excluded.json')) if (home/'excluded.json').exists() else set()
   for job in validate.enumerate_shots():
    if job[0] in rejected:continue
    if not covered(job[2]):validate.evaluate(job)
   for job in jobs(pan.ROOT):
    b,row,s,m=job
    if not .6<=m['end']-m['start']<=16 or covered(m):continue
    extract(job);inspect(job)
    r=predict(b,m)
    kind=classify(r,pan.read(b/'objects.json'))
    if not kind:continue
    audit=pan.check(job)
    if kind=='scenery':
     if audit['maxima'][0]>=13:continue
    elif not pan.still(audit) or pan.secondary(job)['flag']:continue
    if covered(m):continue
    try:pan.publish([(job,kind)])
    except ValueError as e:print('skip',e)
  finally:os.chdir(home)
if __name__=='__main__':
 run(Path(sys.argv[1]).resolve(),int(sys.argv[2]))
