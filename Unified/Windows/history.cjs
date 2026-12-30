const fs=require('fs')
const file='work/history.json'
let records=fs.existsSync(file)?JSON.parse(fs.readFileSync(file,'utf8')):{}
// Arrival order differs from playback timestamps after a reconnect.
let revision=Math.max(0,...Object.values(records).map(x=>x.at))
const revisions=new Map()
function resolve(key,lib){
 if(!/^(?:[a-f0-9]{8}|[a-f0-9-]{36})(:test)?$/.test(key))return
 const prefix=key.split(':')[0]
 const matches=lib.filter(x=>x.id.startsWith(prefix))
 if(matches.length===1)return matches[0].id+(key.endsWith(':test')?':test':'')
}
function snapshot(files,lib){
 const latest={}
 for(const file of files||[]){
 const match=file.match(/-([a-f0-9]{8}) (原片|弹幕|弹幕试看)\.[^.]+$/)
 if(!match)continue
 const key=match[1]+(match[2]==='弹幕试看'?':test':'')
 const id=resolve(key,lib)
 if(!id)continue
 let r=records[id]
 if(!key.endsWith(':test')){
 const x=lib.find(x=>x.id===id)
 if(x.played>0&&x.duration>0&&x.played>=(r?.at||0))r={at:x.played,sec:Math.round((x.pos||0)*x.duration),total:x.duration}
 }
 if(r)latest[key]=r
 }
 return {now:Date.now(),latest}
}
function ingest(updates,lib){
 const changed=new Set()
 if(!updates)return changed
 const next={...records}
 let dirty=false
 for(const [key,r] of Object.entries(updates)){
 const id=resolve(key,lib)
 if(!id||!r)continue
 if(!Number.isSafeInteger(r.at)||r.at>Date.now()+300000||!(r.at>(next[id]?.at||0))||!Number.isInteger(r.sec)||r.sec<0||!Number.isInteger(r.total)||r.total<1||r.sec>r.total)continue
 const prev=next[id]
 const sameCut=prev&&Math.abs(prev.total-r.total)<=Math.max(5,r.total*.02)
 const completed=r.sec>=.9*r.total||!!(sameCut&&(prev.completed||prev.sec>=.9*prev.total))
 next[id]={at:r.at,sec:r.sec,total:r.total,completed}
 changed.add(id);dirty=true
 }
 if(dirty){
 fs.writeFileSync(file+'.tmp',JSON.stringify(next))
 fs.renameSync(file+'.tmp',file)
 records=next
 revision=Math.max(revision+1,...Array.from(changed,id=>next[id].at))
 for(const id of changed)revisions.set(id,revision)
 }
 return changed
}
const checkpoint='work/written.json'
const written=fs.existsSync(checkpoint)?JSON.parse(fs.readFileSync(checkpoint,'utf8')):{}
function pending(){
 return Object.fromEntries(Object.entries(records).filter(([id,r])=>!id.includes(':')&&r.at>(written[id]||0)))
}
function acknowledge(queue,result){
 const next={...written}
 for(const [id,status] of Object.entries(result)){
 if(queue[id]&&['written','newer-or-equal'].includes(status))next[id]=queue[id].at
 }
 fs.writeFileSync(checkpoint+'.tmp',JSON.stringify(next))
 fs.renameSync(checkpoint+'.tmp',checkpoint)
 Object.assign(written,next)
}
function merge(x){
 const {path,src,rel,stamp,localMovie,...v}=x
 const r=records[x.id]
 // The local index may be populated by our own writeback. Only a later
 // desktop server acknowledgment is evidence for this viewing.
 if(r&&x.eid&&r.sec>=30)v.cloudHistory=x.uploadReceipt>=r.at-1000?'ack':'unconfirmed'
 delete v.uploadReceipt
 v.dm=src.length
 v.preview=records[x.id+':test']
 v.sec=Math.round((x.pos||0)*x.duration)
 v.source='电脑'
 if(r&&r.at>=x.played){
 if(r.completed)v.fileCompleted=true
 v.source='PICO';v.played=r.at;v.sec=r.sec;v.duration=r.total;v.pos=r.sec/r.total;v.last=r.at/1000+62135596800
 }
 return v
}
// Headset completion is local evidence only. Never use it as a cloud acknowledgment.
function catalog(lib){
 const rows=lib.map(merge)
 const pending=new Map()
 for(const x of rows){
  if(x.plain||x.special||!(x.eid>0)||x.desktopSeen||x.source!=='PICO'||!(x.pos>=.9))continue
  if(!pending.has(x.aid))pending.set(x.aid,new Set())
  pending.get(x.aid).add(x.eid)
 }
 for(const x of rows){
  const ids=pending.get(x.aid)
  if(!ids)continue
  x.headsetSeen=ids.has(x.eid)
  x.desktopWatched=x.watched
  x.watched=Math.min(x.episodeTotal||Infinity,(x.watched||0)+ids.size)
 }
 return rows
}
// Return only affected series while the library snapshot is unchanged.
function changes(lib,since){
 if(!Number.isSafeInteger(since)||since<=0)return
 const ids=new Set(lib.filter(x=>(revisions.get(x.id)??records[x.id]?.at)>since).map(x=>x.aid))
 if(ids.size>8)return
 const subset=lib.filter(x=>ids.has(x.aid))
 if(subset.length>128)return
 return catalog(subset).map(x=>({id:x.id,sec:x.sec,pos:x.pos,duration:x.duration,played:x.played,last:x.last,
    source:x.source,fileCompleted:!!x.fileCompleted,watched:x.watched,headsetSeen:!!x.headsetSeen,cloudHistory:x.cloudHistory||null}))
}
module.exports={get revision(){return revision},changes,catalog,pending,acknowledge,snapshot,merge,ingest,get version(){return Math.max(0,...Object.values(records).map(x=>x.at))}}
