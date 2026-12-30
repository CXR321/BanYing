const fs=require('fs'),path=require('path'),http=require('http'),{spawn,execFile}=require('child_process'),run=require('util').promisify(execFile)
process.chdir(__dirname)
const history=require('./history.cjs')
const folders=require('./folders.cjs'),cfg=JSON.parse(fs.readFileSync('work/config.json','utf8')),root=cfg.player||'',cache=path.join(root,'Cache'),third=path.join(cache,'ThirdPartyCommentCacheEntity'),ps=process.argv[2],port=38761,token=JSON.parse(fs.readFileSync('work/peer.json','utf8')).key
let libraryStatus='',indexed=false,lib=[],jobs=[],active,online=false,target,loading=false,info='',local=[],free=0
const read=f=>fs.readFileSync(f,'utf8')
function sources(x,lookup){
 const out=[],add=(file,shift=0)=>{if(fs.existsSync(file)&&fs.statSync(file).size>260)out.push({file,shift})}
 add(path.join(cache,'CommentCacheEntity',String(x.eid)))
 for(let r of [].concat(x.rel||[])){
 const gm=r.Url?.match(/gamer\.com\.tw\/animeVideo\.php\?sn=(\d+)/)
 if(gm)add(path.join(third,'gm-'+gm[1]),r.Shift)
 else if(lookup.has(r.Url))add(lookup.get(r.Url),r.Shift)
 }
 return out
}
let cloudBusy=false,lastStreamRead=0,writing=false,retryAfter=0,dbStatus=''
const player=require('./player.cjs')
async function writeHistory(){
 if(cloudBusy||!cfg.writeback||!root||writing||loading||active||pending.size||Date.now()<retryAfter)return
 const all=history.pending(), queue={}
 for(const x of lib){
  const r=all[x.id]
  if(!r||x.plain||r.at<(cfg.writebackSince||0)||r.at<=x.played||r.sec<30)continue
  if(x.pos>=.9&&r.sec/r.total<.9||x.duration>0&&Math.abs(x.duration-r.total)>Math.max(5,x.duration*.02))continue
  queue[x.id]=r
 }
 const last=Math.max(...Object.values(queue).map(r=>r.at))
 if(!Number.isFinite(last)){if(dbStatus)dbStatus='';return}
 if(Date.now()-Math.max(last,history.version,lastStreamRead)<120000)return
 writing=true
 try{
 let restart=false
 try{fs.closeSync(fs.openSync(path.join(cache,'dandanplay.litedb'),'r+'))}
 catch{
  if(!cfg.idleRestart||!await player.idle(root,true)){dbStatus='头显进度已保存，等待弹弹play 停止播放后写入';retryAfter=Date.now()+60000;return}
  restart=true
 }
 if(active||pending.size||Date.now()-Math.max(lastStreamRead,history.version)<120000||Object.entries(queue).some(([id,r])=>history.pending()[id]?.at!==r.at))return
 fs.writeFileSync('work/write-queue.json',JSON.stringify(queue))
 const {stdout}=await run(ps,['-NoProfile','-NonInteractive','-ExecutionPolicy','RemoteSigned','-File','writeback.ps1',...(restart?['-IdleRestart']:[])],{windowsHide:true})
 const result=JSON.parse(stdout.replace(/^\uFEFF/,''))
 history.acknowledge(queue,result)
 setTimeout(refresh,4000)
 dbStatus=Object.keys(result).length===Object.keys(queue).length?'已写入电脑本地':'部分进度等待匹配'
 retryAfter=Date.now()+(restart?600000:60000)
 }catch{
 dbStatus='进度待同步，等待弹弹play 空闲';retryAfter=Date.now()+120000
 }finally{writing=false}
}
let catalog
try{catalog=require('./catalog.cjs').open()}catch(e){console.error('catalog unavailable',e.message)}
function persist(task){
 if(!catalog)return
 try{return task(catalog)}catch(e){console.error('catalog error',e.message);catalog=null}
}
const mapping=require('./mapping.cjs')
let posterTimer
function buildIndependent(){
 try{
  const missing=mapping.build(lib)
  if(cfg.metadata)mapping.posters(missing,(id,hash)=>{
   for(const x of lib)if(x.banying?.bgm===id)x.banying.pic=hash
   if(!posterTimer)posterTimer=setTimeout(()=>{info='封面更新 '+Date.now();posterTimer=null},12000)
  }).catch(()=>{})
 }catch(e){console.error('independent library unavailable',e.message)}
}
let decorationTimer
function decorate(){
 clearTimeout(decorationTimer)
 require('./series.cjs').decorate(lib,cfg.metadata,()=>{
  clearTimeout(decorationTimer)
  decorationTimer=setTimeout(()=>{decorate();persist(c=>c.sync(lib,history.merge));info='片库更新 '+Date.now()},500)
 })
}
async function cacheCovers(rows){
 for(const k of new Set(rows.filter(x=>!x.plain).map(x=>x.pic))){
  if(!/^(?:[a-f0-9]{32}|[a-f0-9]{40})$/i.test(k))continue
  const dest='work/'+k+'.jpg'
  if(fs.existsSync(dest))continue
  const src=k.length===40?path.join(cache,'Image',k):path.join(cache,'LibraryImage',k+'.jpg')
  try{
   if((await fs.promises.stat(src)).size<=4*1024*1024)await fs.promises.copyFile(src,dest,fs.constants.COPYFILE_EXCL)
  }catch{}
 }
}
async function refresh(){
 if(loading||writing)return
 loading=true
 try{
 let index=[],metadataError=false
 if(root)try{
 await run(ps,['-NoProfile','-NonInteractive','-ExecutionPolicy','RemoteSigned','-File','index.ps1'],{windowsHide:true})
 index=JSON.parse(read('work/library.json'))
 }catch{metadataError=true;console.warn("Metadata unavailable; using shared files")}
 const lookup=new Map(),byCount=new Map(), receipts=new Map()
 for(let f of (fs.existsSync(third)?fs.readdirSync(third):[]).filter(f=>f.startsWith('b-'))){
 const file=path.join(third,f),xml=read(file),count=(xml.match(/<Comment /g)||[]).length
 const time=Date.parse(xml.match(/LastEditTime="([^"]+)/)?.[1])
 if(count&&time){if(!byCount.has(count))byCount.set(count,[]);byCount.get(count).push({time,file})}
 }
 for(let f of (fs.existsSync(path.join(root,'Log'))?fs.readdirSync(path.join(root,'Log')):[]).filter(f=>/^\d+\.txt$/.test(f))){
 const log=read(path.join(root,'Log',f))
 for(const hit of log.matchAll(/^(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d) .*?Add play history to server success\. EpisodeId: (\d+)\./gm)){
  const eid=Number(hit[2]),stamp=Date.parse(hit[1].replace(' ','T'))
  if(stamp>(receipts.get(eid)||0))receipts.set(eid,stamp)
 }
 for(let m of log.matchAll(/^(.{19}) .*?Get comments from provider: (https:\/\/[^ ]*bilibili[^ ]*) Count: (\d+)/gm)){
 let a=byCount.get(+m[3])?.filter(v=>Math.abs(v.time-Date.parse(m[1]))<=2000)
 if(a?.length===1)lookup.set(m[2],a[0].file)
 }}
 const scanned=await folders.collect(cfg.libraries||cfg.library,index)
 lib=(persist(c=>c.restore(scanned))||scanned).map(x=>({...x,uploadReceipt:receipts.get(x.eid),src:x.plain?[]:sources(x,lookup)}))
 decorate()
 buildIndependent()
 const matched=lib.filter(x=>!x.plain&&x.eid>0).length
 persist(c=>c.sync(lib,history.merge))
 if(root)cacheCovers(lib)
 const local=lib.filter(x=>x.banying)
 const count=new Set(local.map(x=>x.banying.aid)).size
 libraryStatus=!lib.length?'共享目录里没有可读取的视频。':
  (!metadataError&&catalog?'已匹配 · ':'')+'共享 '+lib.length+' 个视频 · 番映独立分组 '+count+' 部（'+local.length+' 个文件）'+
  (metadataError?' · 弹弹play 暂不可用，已使用本地片库':root?' · 弹弹play 关联 '+matched+' 个文件':'')+
  (!catalog?' · 本地数据库不可用，正在使用临时片库':'')
 indexed=true
 info='同步于 '+new Date().toTimeString().slice(0,8)
 }catch(e){console.error(e.message);info='同步失败，请检查共享目录';libraryStatus='无法扫描共享目录，请检查目录是否存在、有读取权限，移动硬盘是否已连接。'}finally{loading=false}
}
const pending=new Map()
async function comments(x,force=false){
 if(pending.has(x.id))return pending.get(x.id)
 const task=(async()=>{
 const src=await player.fetchSources(root,x,force)
 if(!src.length)return null
 const base='work/dm-'+x.id
 const stamp=JSON.stringify([cfg.smartFilter!==false,src,...[...src.map(s=>s.file),'comments.ps1',...['FilterSettings','CommentAppearanceSettings'].map(n=>path.join(root,'Config',n+'.xml'))].map(f=>fs.statSync(f).mtimeMs)])
 if(!fs.existsSync(base+'.json')||!fs.existsSync(base+'.stamp')||read(base+'.stamp')!==stamp){
 fs.writeFileSync(base+'.in',JSON.stringify(src))
 await run(ps,['-NoProfile','-NonInteractive','-ExecutionPolicy','RemoteSigned','-File','comments.ps1',base+'.in',base+'.tmp'],{windowsHide:true,timeout:24000})
 fs.renameSync(base+'.tmp',base+'.json')
 fs.writeFileSync(base+'.stamp',stamp)
 }
 const file=base+'.json'
 if(fs.statSync(file).size>15000000)throw Error('弹幕文件过大')
 const count=JSON.parse(read(file)).rows.length
 return count?{file,count}:null
 })()
 pending.set(x.id,task)
 try{return await task}finally{pending.delete(x.id)}
}
let upload
async function transfer(j,file,name){
 if(j.cancel||!online)throw Error('请打开头显番映')
 if(!folders.allowed(cfg.libraries||cfg.library,file))throw Error('文件不在共享目录');if(free<fs.statSync(file).size+100000000)throw Error('头显空间不足')
 await upload(j,file,name)
 if(!local.includes(name))local.push(name)
}
async function pump(){
 if(active)return
 const j=jobs.find(j=>!j.done)
 if(!j)return
 active=j
 const x=j.x
 try{
 if(j.cancel)throw Error('已取消')
 
 if(j.mode==='raw'){
 const stem=Array.from(x.plain?'视频 '+x.name:x.title+' '+x.ep).slice(0,48).join('').replace(/[^\p{L}\p{N} ._-]/gu,'_').trim()+'-'+x.id.slice(0,8)+' 原片'
 const name=stem+path.extname(x.path)
 if(!local.includes(name))await transfer(j,x.path,name)
 try{
 const subs=folders.tracks(cfg.libraries||cfg.library,x)
 for(const t of subs.filter(t=>t.score>0).slice(0,8)){
  const suffix='.'+t.name.replace(/[^a-zA-Z0-9.一-鿿_-]/g,'_').slice(-65)
  if(!local.includes(stem+suffix))await transfer(j,t.file,stem+suffix)
 }
 }catch(e){if(j.cancel)throw e;console.warn('Subtitle download skipped')}
 if(!local.includes(name))throw Error('未找到目标文件')
 }
 if(x.plain||!x.eid){j.note='原片已就绪';return}
 j.note='同步弹幕'
 try{
 if(j.mode==='refresh'||!x.src.length)await refresh()
 const dm=await comments(lib.find(item=>item.id===x.id)||x,j.mode==='refresh')
 if(dm){
 if(j.cancel||!online)throw Error()
 await upload(j,dm.file,x.id.slice(0,8)+'.dm.json')
 j.note=(j.mode==='raw'?'原片已就绪 · ':'已更新 · ')+dm.count+' 条弹幕'
 }else j.note=j.mode==='raw'?'原片已就绪 · 电脑暂无弹幕':'暂无新弹幕，保留本地缓存'
 }catch(e){console.error(e.message);j.note=j.cancel?'已取消':'弹幕同步失败，可重试'}
 }catch(e){j.note=j.cancel?'已取消':e.message;console.error(e.message)}
 finally{j.done=true;active=null;pump()}
}
async function readBlock({id,offset}){
 lastStreamRead=Date.now()
 const x=lib.find(v=>v.id===id)
 if(!x||!folders.allowed(cfg.libraries||cfg.library,x.path)||!Number.isSafeInteger(offset)||offset<0||offset>=x.size)return Buffer.alloc(0)
 const file=await fs.promises.open(x.path,'r')
 try{
 const buf=Buffer.alloc(Math.min(x.size-offset,1048576))
 const {bytesRead}=await file.read(buf,0,buf.length,offset)
 return buf.subarray(0,bytesRead)
 }finally{await file.close()}
}
const server=http.createServer(async(req,res)=>{
 try{
 const u=new URL(req.url,'http://localhost'),p=u.pathname
 if(p==='/'){return res.writeHead(404).end()}
 if(req.headers['x-shelf']!==token)return res.writeHead(403).end()
 if(p==='/state'&&u.searchParams.has('cast'))return res.end(JSON.stringify(require('./cast.cjs')(u.searchParams)))
 if(/^\/img\/[a-f0-9]{32,40}$/i.test(p)){
 const k=p.slice(5)
 const art=folders.movieImage(cfg.libraries||cfg.library,lib,k)
 if(art){
  res.setHeader('Content-Type',art[0]===137?'image/png':'image/jpeg')
  return res.end(art)
 }
 if(!lib.some(x=>x.pic===k||x.banying?.pic===k))return res.writeHead(404).end()
 const f=fs.existsSync('work/'+k+'.jpg')?'work/'+k+'.jpg':k.length===40?path.join(cache,'Image',k):path.join(cache,'LibraryImage',k+'.jpg')
 res.setHeader('Content-Type','image/jpeg');return res.end(fs.readFileSync(f))
 }
 res.setHeader('Content-Type','application/json')
 if(p==='/state' && u.searchParams.has('pan')){
  const data=await require('./pan.cjs')(u,lib,file=>folders.allowed(cfg.libraries||cfg.library,file)).catch(()=>null)
  res.setHeader('Content-Type','application/octet-stream')
  return res.end(data||Buffer.alloc(0))
 }
 if(p==='/subtitle'){
 const id=u.searchParams.get('id')||''
 if(!/^(?:[a-f0-9]{8}|[a-f0-9-]{36})$/.test(id))throw Error('Bad id')
 const matches=lib.filter(x=>x.id.startsWith(id))
 if(matches.length!==1)return res.end('{}')
 return res.end(JSON.stringify(await folders.withEmbedded(cfg.libraries||cfg.library,matches[0],u.searchParams.get('pick')||'auto',root)))
 }
 if(p==='/danmaku'){
 const id=u.searchParams.get('id')
 if(!/^[a-f0-9]{8}$/.test(id))throw Error()
 if(lib.some(x=>(x.plain||!x.eid)&&x.id.startsWith(id)))return res.end('{}')
 if(!lib.some(x=>x.id.startsWith(id)))await refresh()
 const matches=lib.filter(x=>x.id.startsWith(id))
 const dm=matches.length===1&&await comments(matches[0],u.searchParams.get('force')==='1')
 return res.end(dm?fs.readFileSync(dm.file):'{}')
 }
 if(p==='/list')return res.end(JSON.stringify(history.catalog(lib)))
 if(req.method==='POST'){
 if(p==='/cloud'){
  const x=lib.find(v=>v.id===u.searchParams.get('id'))
  const row=x&&history.merge(x)
  if(!cfg.writeback||!root||!x||x.plain||!x.eid||!x.duration||row.cloudHistory!=='unconfirmed'||row.pos<.90||!folders.allowed(cfg.libraries||cfg.library,x.path))return res.end('{"status":"unavailable"}')
  if(writing||cloudBusy||active||Date.now()-lastStreamRead<15000)return res.end('{"status":"busy"}')
  cloudBusy=true
  try{
   const status=await player.cloud(root,row)
   if(status==='ack')x.uploadReceipt=Date.now()
   return res.end(JSON.stringify({status}))
  }catch{return res.end('{"status":"failed"}')}
  finally{cloudBusy=false}
 }
 if(p==='/sync'){await refresh()}
 if(p==='/add'){
 const mode=u.searchParams.get('mode')
 if(!['raw','refresh'].includes(mode))throw Error()
 for(const id of u.searchParams.getAll('id').reverse()){
 let x=lib.find(x=>x.id===id)
 if(x&&!jobs.some(j=>!j.done&&j.id===id&&j.mode===mode))jobs.unshift({x,id,mode,note:'等待中'})
 }
 jobs.sort((a,b)=>Number(!!a.done)-Number(!!b.done));pump()
 }
 if(p==='/cancel'){const j=jobs.find(j=>!j.done&&j.id===u.searchParams.get('id')&&j.mode===u.searchParams.get('mode'));if(j){j.cancel=true;j.proc?.kill();if(j!==active){j.done=true;j.note='已取消'}}}
 }
 const since=Number(u.searchParams.get('since'))
 const updates=p==='/state'&&since>0&&since<history.revision?history.changes(lib,since):undefined
 res.end(JSON.stringify({updates,banying:true,libraryStatus,initializing:loading&&!indexed,subtitles:true,online,info:dbStatus?info+" · "+dbStatus:info,version:history.revision,loading,free,local,jobs:jobs.map(({id,mode,note,done})=>({id,mode,note,done}))}))
 }catch(e){console.error(e.message);res.writeHead(500).end()}
})
server.listen(port,'127.0.0.1',async()=>{
 setInterval(writeHistory,15000)
 upload=require('./link.cjs')(token,port,(ok,m)=>{
 online=ok
 if(m?.progress){const ids=history.ingest(m.progress,lib);if(ids.size)persist(c=>c.update(lib,ids,history.merge))}
 if(m?.files){local=m.files;free=m.free}
 if(m?.url==='ping'&&indexed)return history.snapshot(local,lib)
 },readBlock)
 await refresh()
 setInterval(()=>{if(!active&&online)refresh()},300000)
})

