// A single low priority process handles only the current playback window.
// The HTTP request never waits for inference or touches the movie stream socket.
const fs=require('node:fs/promises'),path=require('node:path'),crypto=require('node:crypto')
const {spawn}=require('node:child_process'), os=require('node:os')
const home=path.join(process.env.LOCALAPPDATA||os.homedir(),'BanYingPanWork')
let busy=false,retryAt=0
async function schedule(file,dir,ms){
 if(busy||Date.now()<retryAt||os.freemem()<3*1024**3)return
 busy=true
 try{
  const cfg=JSON.parse(await fs.readFile(path.join(home,'worker.json'),'utf8'))
  if(!cfg.enabled)return
  const block=Math.floor(ms/36000)*36
  // Prefer a future window when the current one has almost finished.
  const order=ms%36000>20000?[block+36,block+72,block]:[block,block+36,block+72]
  const markers=path.join(dir,'checked')
  await fs.mkdir(markers,{recursive:true})
  const disk=await fs.statfs(dir)
  if(disk.bavail*disk.bsize<5*1024**3)return
  for(const start of order){
   const done=path.join(markers,start+'.ok')
   if(await fs.stat(done).catch(()=>null))continue
   const child=spawn(cfg.python,['-X','utf8',cfg.worker,file,String(start)],{
    cwd:home,windowsHide:true,stdio:['ignore','ignore','pipe'],timeout:300000,
    env:{...process.env,PAN_OUTPUT:'out',PAN_CACHE:path.dirname(dir),PAN_CPU:'1',PAN_FFMPEG:cfg.ffmpeg,
     PYTHONPATH:cfg.dependencies||'',PYTHONDONTWRITEBYTECODE:'1',OPENBLAS_NUM_THREADS:'1',OMP_NUM_THREADS:'1'}})
   let err=''
   child.stderr.on('data',b=>{err=(err+b).slice(-1400)})
   child.once('spawn',()=>{try{os.setPriority(child.pid,os.constants.priority.PRIORITY_LOW)}catch{}})
   const ok=await new Promise(resolve=>{
    child.once('error',()=>resolve(false))
    child.once('close',code=>resolve(code===0))
   })
   if(ok)await fs.writeFile(done,'1')
   else {retryAt=Date.now()+90000;await fs.writeFile(path.join(home,'last-error.log'),err||'worker unavailable')}
   break
  }
 }catch{retryAt=Date.now()+30000}
 finally{busy=false}
}
module.exports=async function pan(url,lib,allowed,root=path.join(process.env.LOCALAPPDATA,'BanYingPan')){
 const id=url.searchParams.get('id'), name=url.searchParams.get('pan')
 if(!/^[0-9a-f-]{36}$/.test(id)||! /^(index\.json|[0-9a-f]{64}\.png)$/.test(name))return
 const row=lib.find(v=>v.id===id)
 if(!row||!allowed(row.path))return
 const h=await fs.open(row.path,'r')
 let key
 try{
  const s=await h.stat()
  if(s.size!==row.size||s.size<65536)return
  const data=Buffer.alloc(65536)
  if((await h.read(data,0,data.length,0)).bytesRead!==data.length)return
  key=crypto.createHash('sha256').update(s.size+':').update(data).digest('hex')
 }finally{await h.close()}
 const dir=path.join(root,key)
 const time=Number(url.searchParams.get('ms'))
 const live=url.searchParams.has('ms')&&Number.isSafeInteger(time)&&time>=0&&time<=86400000
 if(name==='index.json'&&live)void schedule(row.path,dir,time)
 const index=await fs.readFile(path.join(dir,'index.json')).catch(()=>null)
 if(!index||index.length>2000000)return
 if(name==='index.json'){
  if(!live)return index
  const obj=JSON.parse(index)
  obj.shots=obj.shots.filter(s=>s.end>time-5000&&s.start<=time+45000)
  return Buffer.from(JSON.stringify(obj))
 }
 if(!JSON.parse(index).shots.some(s=>s.sha+'.png'===name))return
 const file=path.join(dir,name)
 const size=(await fs.stat(file)).size
 if(size>15000000)return
 if(!url.searchParams.has('part'))return fs.readFile(file)
 const offset=Number(url.searchParams.get('part'))
 if(!Number.isSafeInteger(offset)||offset<0||offset>=size)return
 const pic=await fs.open(file,'r')
 try{
  const buf=Buffer.alloc(Math.min(262144,size-offset)+4)
  buf.writeInt32BE(size)
  const {bytesRead}=await pic.read(buf,4,buf.length-4,offset)
  if(bytesRead===buf.length-4)return buf
 }finally{await pic.close()}
}
