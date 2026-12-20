const fs=require('node:fs'),path=require('node:path')
async function player(root){
 const xml=fs.readFileSync(path.join(root,'Config','WebHostSettings.xml'),'utf8')
 const port=Number(xml.match(/<Port>(\d+)<\/Port>/)?.[1])
 const token=xml.match(/<ApiToken>([^<]+)<\/ApiToken>/)?.[1]
 if(!port)throw Error('remote disabled')
 const base='http://127.0.0.1:'+port+'/api/v1/'
 const hello=await fetch(base+'welcome',{redirect:'error',signal:AbortSignal.timeout(1500)}).then(r=>r.json())
 if(!/dandanplay/i.test(hello.message)||hello.tokenRequired&&!token)throw Error('remote not ready')
 return async(route,timeout=3500)=>{
  const res=await fetch(base+route,{redirect:'error',headers:hello.tokenRequired?{Authorization:'Bearer '+token}:{},signal:AbortSignal.timeout(timeout)})
  if(!res.ok)throw Error('remote HTTP '+res.status)
  return res
 }
}
async function fetchSources(root,x,force){
 const src=x.src.filter(s=>fs.existsSync(s.file))
 if(!root||x.plain||!x.eid||!/^[a-f0-9-]{36}$/.test(x.id))return src
 const native=path.join(root,'Cache','CommentCacheEntity',String(x.eid))
 const live='work/live-'+x.id+'.xml'
 const good=f=>fs.existsSync(f)&&fs.statSync(f).size>260
 if(!force&&good(native))return src.some(s=>s.file===native)?src:[{file:native,shift:0},...src]
 if(!force&&good(live)&&Date.now()-fs.statSync(live).mtimeMs<3600000)return [{file:live,shift:0}]
 try{
  const request=await player(root)
  const xml=await (await request('comment/id/'+x.id,12000)).text()
  if(!/<d\s+p=/.test(xml)||xml.length>15000000)throw Error('empty')
  // Prefer the native cache for user IDs and time offsets. Remote XML already merges providers.
  if(good(native)&&!force)return [{file:native,shift:0},...src.filter(s=>s.file!==native)]
  fs.writeFileSync(live+'.tmp',xml)
  fs.renameSync(live+'.tmp',live)
  return [{file:live,shift:0}]
 }catch{
  if(src.length)return src
  return good(live)?[{file:live,shift:0}]:[]
 }
}
async function idle(root,allowDownloads=false){
 const request=await player(root)
 const state=await (await request('current/video')).json()
 if(state.Playing!==false||state.Duration!==0||state.Seekable!==false)return false
 if(allowDownloads)return true
 const tasks=await (await request('download/tasks')).json()
 return Array.isArray(tasks)&&tasks.every(t=>t.IsDeleted||t.StateText==='Stopped')
}
// Explicit one-episode action only. Let the logged-in desktop player
// handle authentication. Never treat HTTP success or a local write as a cloud receipt.
async function submitViewing(root,x,request,receipt,delay=ms=>new Promise(resolve=>setTimeout(resolve,ms))){
 const current=async()=> (await request('current/video',1600)).json()
 const same=v=>Number(v.EpisodeId)===Number(x.eid)&&v.Seekable&&Math.abs(v.Duration-x.duration*1000)<5000
 const idleState=await current()
 if(idleState.Playing!==false||idleState.Duration!==0)return 'busy'
 await request('load/id/'+x.id,4000)
 let matched=false
 try{
  for(let i=0;i<20;i++){
   await delay(300)
   const v=await current()
   if(!same(v))continue
   matched=true
   // Do not seek into automatic next-episode playback.
   await request('control/seek/'+Math.max(0,Math.min(x.sec*1000,v.Duration-20000)))
   for(let j=0;j<16;j++){
    await delay(500)
    if(receipt())return 'ack'
    if(!same(await current()))return 'changed'
   }
   return 'unconfirmed'
  }
  return 'mismatch'
 }finally{
  if(matched&&same(await current()))await request('control/stop')
 }
}
async function cloud(root,x){
 if(!await idle(root))return 'busy'
 const request=await player(root)
 const now=new Date()
 const log=path.join(root,'Log',[now.getFullYear(),String(now.getMonth()+1).padStart(2,'0'),String(now.getDate()).padStart(2,'0')].join('')+'.txt')
 const start=fs.existsSync(log)?fs.statSync(log).size:0
 return submitViewing(root,x,request,()=>{
  if(!fs.existsSync(log))return false
  const file=fs.openSync(log,'r')
  try{
   const tail=Buffer.alloc(256*1024)
   const len=fs.readSync(file,tail,0,tail.length,start)
   return tail.toString('utf8',0,len).includes('Add play history to server success. EpisodeId: '+x.eid+'.')
  }finally{fs.closeSync(file)}
 })
}
module.exports={fetchSources,idle,cloud,submitViewing}
