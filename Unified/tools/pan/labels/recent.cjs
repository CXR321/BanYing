const fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto'),{execFileSync}=require('node:child_process')
const root=path.resolve(process.argv[2]),work=path.dirname(root),bridge=path.resolve(process.argv[3])
const read=f=>JSON.parse(fs.readFileSync(f,'utf8').replace(/^\uFEFF/,''))
const cfg=read(path.join(work,'worker.json')),ff=cfg.ffmpeg
const activeFile=path.join(root,'active.json')
const active=[]
const closed=new Set(process.argv.slice(4))
function publish(){
 fs.writeFileSync(activeFile+'.tmp',JSON.stringify(active))
 fs.renameSync(activeFile+'.tmp',activeFile)
}
const list=read(path.join(bridge,'library.json'))
const store=path.join(root,'recent.json')
const rows=fs.existsSync(store)?read(store):[]
const save=()=>{fs.writeFileSync(store+'.tmp',JSON.stringify(rows));fs.renameSync(store+'.tmp',store)}
async function run(){
 const response=await fetch('http://127.0.0.1:38751/list',{headers:{'X-Shelf':fs.readFileSync(path.join(bridge,'key'),'utf8').trim()},signal:AbortSignal.timeout(8000)})
 const times=new Map((await response.json()).map(x=>[x.id,x.played||0]))
 const recent=list.filter(x=>x.aid&&times.get(x.id)).sort((a,b)=>times.get(b.id)-times.get(a.id)).slice(0,10)
 let added=0
 const jobs=[]
 try{require('os').setPriority(0,require('os').constants.priority.PRIORITY_LOW)}catch{}
 for(const x of recent){
  if(!fs.existsSync(x.path))continue
  const data=Buffer.alloc(65536),fd=fs.openSync(x.path,'r')
  try{fs.readSync(fd,data,0,data.length,0)}finally{fs.closeSync(fd)}
  const key=crypto.createHash('sha256').update(x.size+':').update(data).digest('hex')
  const dir=path.join(process.env.LOCALAPPDATA,'BanYingPan',key,'checked')
  const played=times.get(x.id)
  const video='9-'+BigInt('0x'+key.slice(0,15))
  if(active.some(v=>v.id===video))continue
  const series=String(x.title).slice(0,80)+' · '+(x.ep&&x.ep!==x.name?x.ep:'正片')
  active.push({id:video,series,played})
  jobs.push({x,video,series,played,dir})
 }
 if(!active.length)return
 publish()
 const scans=jobs.filter(j=>!closed.has(j.video)).map(j=>{
  j.checkpoint=path.join(root,'scans',j.video+'.json')
  j.state=fs.existsSync(j.checkpoint)?read(j.checkpoint):{start:0}
  j.has=rows.some(r=>r.key.startsWith(j.video+'-'))
  return j
 }).filter(j=>!j.state.finished).sort((a,b)=>Number(a.has)-Number(b.has)||a.state.start-b.state.start)
 const job=scans[0]
 if(job&&fs.existsSync(cfg.python)&&fs.statfsSync(root).bavail*fs.statfsSync(root).bsize>5e9){
  try{
   execFileSync(cfg.python,['-X','utf8',path.join(__dirname,'discover.py'),job.x.path,job.checkpoint],{
    windowsHide:true,timeout:90000,env:{...process.env,PAN_CPU:'1',PAN_FFMPEG:ff,PYTHONPATH:cfg.dependencies||'',PYTHONDONTWRITEBYTECODE:'1',OPENBLAS_NUM_THREADS:'1'}})
  }catch{console.warn('scan unavailable')}
 }
 for(const {x,video,series,played,dir,checkpoint} of jobs){
  if(closed.has(video))continue
  const decisions=(fs.existsSync(dir)?fs.readdirSync(dir):[]).filter(n=>/^\d+\.json$/.test(n)).flatMap(n=>read(path.join(dir,n)).decisions||[]).filter(([a,b])=>b-a>=.6&&b-a<=15).sort((a,b)=>a[0]-b[0])
  if(fs.existsSync(checkpoint)){
   for(const d of read(checkpoint).decisions)if(!decisions.some(other=>d[0]<other[1]&&d[1]>other[0]))decisions.push(d)
   decisions.sort((a,b)=>a[0]-b[0])
  }
  let last=-1
  for(const [start,end,reason] of decisions){
   if(start<last)continue
   last=end
   const id=video+'-'+ Math.round(start*1000)+'-'+Math.round(end*1000)
   const old=rows.find(r=>r.key===id)
   if(old){old.played=played;continue}
   if(added>=24 || fs.statfsSync(root).bavail*fs.statfsSync(root).bsize<5e9)continue
   const a=Math.max(0,start-.55),file=path.join(root,'clips',id+'.mp4')
   execFileSync(ff,['-v','error','-nostdin','-y','-ss',String(a),'-threads','2','-i',x.path,'-t',String(end+.55-a),'-map','0:v:0','-map_metadata','-1','-an','-vf','scale=1280:-2','-pix_fmt','yuv420p','-c:v','libx264','-preset','veryfast','-threads','3','-crf','17','-movflags','+faststart',file],{windowsHide:true,timeout:90000})
   rows.push({key:id,video,series,played,x:start,y:end,a,reason})
   save();added++
  }
  console.log(series,decisions.length)
 }
 save();console.log('added',added)
}
run().catch(e=>{console.error(e.message.slice(0,100));process.exitCode=1})
