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
async function idle(root){
 const request=await player(root)
 const state=await (await request('current/video')).json()
 if(state.Playing!==false||state.Duration!==0||state.Seekable!==false)return false
 const tasks=await (await request('download/tasks')).json()
 return Array.isArray(tasks)&&tasks.every(t=>t.IsDeleted||t.StateText==='Stopped')
}
module.exports={fetchSources,idle}
