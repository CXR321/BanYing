const fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto'),{execFileSync}=require('node:child_process')
const root=path.resolve(process.argv[2]),work=path.dirname(root),bridge=path.resolve(process.argv[3])
const read=f=>JSON.parse(fs.readFileSync(f,'utf8').replace(/^\uFEFF/,''))
const ff=read(path.join(work,'worker.json')).ffmpeg
const list=read(path.join(bridge,'library.json'))
const store=path.join(root,'recent.json')
const rows=fs.existsSync(store)?read(store):[]
const save=()=>{fs.writeFileSync(store+'.tmp',JSON.stringify(rows));fs.renameSync(store+'.tmp',store)}
async function run(){
 const response=await fetch('http://127.0.0.1:38751/list',{headers:{'X-Shelf':fs.readFileSync(path.join(bridge,'key'),'utf8').trim()},signal:AbortSignal.timeout(8000)})
 const times=new Map((await response.json()).map(x=>[x.id,x.played||0]))
 const recent=list.filter(x=>x.aid&&times.get(x.id)).sort((a,b)=>times.get(b.id)-times.get(a.id)).slice(0,10)
 let added=0
 for(const x of recent){
  if(!fs.existsSync(x.path))continue
  const data=Buffer.alloc(65536),fd=fs.openSync(x.path,'r')
  try{fs.readSync(fd,data,0,data.length,0)}finally{fs.closeSync(fd)}
  const key=crypto.createHash('sha256').update(x.size+':').update(data).digest('hex')
  const dir=path.join(process.env.LOCALAPPDATA,'BanYingPan',key,'checked')
  if(!fs.existsSync(dir))continue
  const played=times.get(x.id)
  const decisions=fs.readdirSync(dir).filter(n=>/^\d+\.json$/.test(n)).flatMap(n=>read(path.join(dir,n)).decisions||[]).filter(([a,b])=>b-a>=.6&&b-a<=15).sort((a,b)=>a[0]-b[0])
  const series=String(x.title).slice(0,80)+' · '+(x.ep&&x.ep!==x.name?x.ep:'正片')
  let last=-1
  for(const [start,end,reason] of decisions){
   if(start<last)continue
   last=end
   const id='9-'+BigInt('0x'+key.slice(0,15))+'-'+Math.round(start*1000)+'-'+Math.round(end*1000)
   const old=rows.find(r=>r.key===id)
   if(old){old.played=played;continue}
   if(added>=24)continue
   const a=Math.max(0,start-.55),file=path.join(root,'clips',id+'.mp4')
   execFileSync(ff,['-v','error','-nostdin','-y','-ss',String(a),'-threads','2','-i',x.path,'-t',String(end+.55-a),'-map','0:v:0','-map_metadata','-1','-an','-vf','scale=1280:-2','-pix_fmt','yuv420p','-c:v','libx264','-preset','veryfast','-threads','3','-crf','17','-movflags','+faststart',file],{windowsHide:true,timeout:90000})
   rows.push({key:id,series,played,x:start,y:end,a,reason})
   save();added++
  }
  console.log(series,decisions.length)
 }
 save();console.log('added',added)
}
run().catch(e=>{console.error(e.message.slice(0,100));process.exitCode=1})
