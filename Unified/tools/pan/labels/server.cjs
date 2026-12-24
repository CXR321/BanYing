const fs=require('node:fs'),path=require('node:path'),http=require('node:http')
const {DatabaseSync}=require('node:sqlite'),{randomBytes}=require('node:crypto'),{spawn}=require('node:child_process')
const root=path.resolve(process.argv[2]),port=Number(process.env.PORT||39148)
const db=new DatabaseSync(path.join(root,'labels.sqlite'))
db.exec('CREATE TABLE IF NOT EXISTS votes(person TEXT,clip TEXT,label TEXT,reason TEXT,stamp INTEGER, PRIMARY KEY(person,clip))')
db.exec('CREATE TABLE IF NOT EXISTS closed(video TEXT PRIMARY KEY)')
const closed=new Set(db.prepare('SELECT video FROM closed').all().map(r=>r.video))
let videos=[],retryAfter=0,report=''
let clips=new Map(),rows=[],tunnel=null,url='',status='',syncing=false
function load(){
 const read=name=>JSON.parse(fs.readFileSync(path.join(root,name),'utf8').replace(/^\uFEFF/,''))
 rows=(fs.existsSync(path.join(root,'recent.json'))?read('recent.json'):[]).concat(read('rows.json')).sort((a,b)=>(b.played||0)-(a.played||0)||a.x-b.x)
 videos=fs.existsSync(path.join(root,'active.json'))?read('active.json').slice(0,10):[]
 const manual=!process.argv[3]&&!videos.length
 clips=new Map()
 if(manual)videos=[...new Map(rows.map(r=>[r.series||'样本',r])).values()].slice(0,10).map((r,i)=>({id:'m'+i,series:r.series||'样本'}))
 for(const r of rows){
  const video=manual?videos.find(v=>v.series===(r.series||'样本')):videos.find(v=>r.key.startsWith(v.id+'-'))
  if(!video)continue
  if(!/^[0-9-]+$/.test(r.key)||!fs.existsSync(path.join(root,'clips',r.key+'.mp4')))continue
  clips.set(r.key,{id:r.key,start:r.x-r.a,end:r.y-r.a,video:video.id,series:video.series})
 }
}
load()
function exportData(){
 const votes=db.prepare('SELECT * FROM votes').all()
 fs.writeFileSync(path.join(root,'labels.jsonl'),[...new Set(rows.map(r=>r.key))].map(k=>JSON.stringify({key:k,candidates:rows.filter(r=>r.key===k),votes:votes.filter(v=>v.clip===k)})).join('\n'))
}
if(process.argv[3]==='export'){exportData();process.exit()}
function share(){
 if(tunnel||Date.now()<retryAfter)return
 const exe=path.join(process.env['ProgramFiles(x86)']||'','cloudflared','cloudflared.exe')
 const child=spawn(fs.existsSync(exe)?exe:'cloudflared',['tunnel','--no-autoupdate','--protocol','http2','--url','http://127.0.0.1:'+port],{windowsHide:true})
 tunnel=child;status='正在连接…'
 let logs=''
 child.stderr.on('data',chunk=>{
  if(tunnel!==child)return
  logs=(logs+chunk).slice(-16000)
  const found=logs.match(/https:\/\/[a-z0-9-]+\.trycloudflare\.com/)
  if(found&&logs.includes('Registered tunnel connection')){url=found[0];status=''}
 })
 child.on('error',()=>{status='外网启动失败，请检查 cloudflared'})
 child.on('close',()=>{if(tunnel===child){tunnel=null;url='';if(logs.includes('429')){retryAfter=Date.now()+300000;status='Cloudflare 限流，5 分钟后请重试'}else status='外网已断开，请重试'}})
}
function update(){
 if(syncing)return
 syncing=true;report='正在同步最近 10 个视频…'
 const child=spawn(process.execPath,[path.join(__dirname,'recent.cjs'),root,process.argv[3]||'',...closed],{windowsHide:true,stdio:'ignore'})
 child.on('close',code=>{
  syncing=false;const n=clips.size
  load();report=code?'更新失败，请检查电脑片库与插帧组件':'上次更新 '+new Date().toLocaleTimeString('zh-CN')
 })
}
let direct=null,directUrl=''
function address(){
 const all=Object.values(require('node:os').networkInterfaces()).flat()
 return all.find(a=>a.family==='IPv6'&&!a.internal&&/^[23]/.test(a.address))?.address
}
function stopDirect(){
 direct?.close();direct?.closeAllConnections();direct=null;directUrl=''
}
let firewallBusy=false
function firewall(allow){
 if(firewallBusy)return
 firewallBusy=true
 status='等待 Windows 管理员确认…'
 const command=`try { $p=Start-Process powershell.exe -Verb RunAs -Wait -PassThru -WindowStyle Hidden -ArgumentList ('-NoProfile -File "'+$env:BY_RULE+'" -Mode ${allow?'Allow':'Remove'}'); exit $p.ExitCode } catch { exit 1 }`
 const child=spawn('powershell.exe',['-NoProfile','-Command',command],{
  env:{...process.env,BY_RULE:path.join(__dirname,'firewall.ps1')},windowsHide:true,stdio:'ignore'})
 child.on('error',()=>{status='无法启动 Windows 防火墙设置'})
 child.on('close',code=>{
  firewallBusy=false
  status=code?'操作已取消或系统不允许修改防火墙':allow?'已放行 IPv6 访客端口，请从异地网络验证':'已撤销访客放行规则'
 })
}
function startDirect(){
 const ip=address()
 if(!ip||direct)return
 const server=direct=listen(false,ip)
 server.once('error',()=>{if(server===direct){direct=null;directUrl='';status='IPv6 监听失败'}})
 server.once('listening',()=>{if(server===direct)directUrl='http://['+ip+']:'+port+'/'})
}
function listen(admin,bind='127.0.0.1'){
 return http.createServer(async(req,res)=>{
 res.setHeader('Cache-Control','no-store')
 res.setHeader('Referrer-Policy','no-referrer')
 res.setHeader('X-Content-Type-Options','nosniff')
 res.setHeader('Content-Security-Policy',"default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'")
 function send(code,obj){res.writeHead(code,{'Content-Type':'application/json'});res.end(JSON.stringify(obj))}
 try{
 if(admin&&req.headers.host!=='127.0.0.1:'+(port+1))return send(403,{})
 if(req.url==='/'){
  res.setHeader('Content-Type','text/html;charset=utf-8');return res.end(fs.readFileSync(path.join(__dirname,'index.html')))
 }
 if(admin&&req.url==='/manage'&&req.method==='POST'&&req.headers['x-label']==='1'){
  switch(req.headers['x-command']){
   case 'allow':if(directUrl)firewall(true);break
   case 'remove':stopDirect();firewall(false);break
   case 'direct':startDirect();break
   case 'disconnect':stopDirect();break
   case 'start':share();break
   case 'open':case 'close':{
    const id=req.headers['x-video']
    if(!videos.some(v=>v.id===id))return send(404,{})
    if(req.headers['x-command']==='close'){
     db.prepare('INSERT OR IGNORE INTO closed VALUES(?)').run(id);closed.add(id)
    }else{
     db.prepare('DELETE FROM closed WHERE video=?').run(id);closed.delete(id)
    }
    break
   }
   case 'stop':tunnel?.kill();tunnel=null;url='';status='分享已关闭';break
   case 'recent':update();break
   case 'export':exportData();status='已导出至 '+path.join(root,'labels.jsonl');break
  }
  return send(200,{url,directUrl,ip:address(),active:!!tunnel,status,report,retry:Math.max(0,Math.ceil((retryAfter-Date.now())/1000)),syncing,total:db.prepare('SELECT count(*) AS n FROM votes').get().n})
 }
 let who=admin?'本机':/(?:^|; *)annotator=([a-f0-9]{32})/.exec(req.headers.cookie||'')?.[1]
 if(!who){
  if(req.url!=='/list')return send(403,{})
  who=randomBytes(16).toString('hex')
  res.setHeader('Set-Cookie','annotator='+who+'; HttpOnly; SameSite=Strict; Path=/; Max-Age=31536000'+(req.headers['x-forwarded-proto']==='https'?'; Secure':''))
 }
 const allowed=id=>clips.has(id)&&(admin||!closed.has(clips.get(id).video))
 if(req.url==='/list'){
  const visible=[...clips.values()].filter(c=>allowed(c.id))
  const votes=db.prepare('SELECT clip,label,reason FROM votes WHERE person=?').all(who).filter(v=>allowed(v.clip))
  const all=admin?db.prepare('SELECT person,clip,stamp FROM votes').all():[]
  const episodes=videos.filter(v=>admin||!closed.has(v.id)).map(v=>{
   const ids=new Set(visible.filter(c=>c.video===v.id).map(c=>c.id))
   const result={id:v.id,series:v.series,total:ids.size,mine:votes.filter(r=>ids.has(r.clip)).length}
   if(admin){
    const entries=all.filter(r=>ids.has(r.clip))
    Object.assign(result,{closed:closed.has(v.id),people:new Set(entries.map(e=>e.person)).size,covered:new Set(entries.map(e=>e.clip)).size,
      count:entries.length,last:entries.reduce((t,e)=>Math.max(t,e.stamp),0)})
   }
   return result
  })
  return send(200,{admin,episodes,clips:visible,votes})
 }
 if(req.url==='/vote'&&req.method==='POST'&&req.headers['x-label']==='1'){
  let raw=''
  for await(const chunk of req){raw+=chunk;if(raw.length>1024)return send(413,{})}
  const {id,label,reason}=JSON.parse(raw)
  if(!allowed(id))return send(410,{})
  if(!['scene','still','no','unsure'].includes(label)||typeof reason!=='string'||reason.length>120)return send(400,{})
  db.prepare('INSERT OR REPLACE INTO votes VALUES(?,?,?,?,?)').run(who,id,label,reason,Date.now())
  return send(200,{ok:true})
 }
 const id=req.url.slice(6)
 if(!req.url.startsWith('/clip/')||!allowed(id))return send(404,{})
 const file=path.join(root,'clips',id+'.mp4'),size=fs.statSync(file).size
 const range=/^bytes=(\d+)-(\d*)$/.exec(req.headers.range||'')
 const start=Number(range?.[1]||0),end=Math.min(size-1,Number(range?.[2]||size-1))
 if(start>end)return send(416,{})
 if(range)res.setHeader('Content-Range','bytes '+start+'-'+end+'/'+size)
 res.writeHead(range?206:200,{'Content-Type':'video/mp4','Accept-Ranges':'bytes','Content-Length':end-start+1})
 const stream=fs.createReadStream(file,{start,end})
 res.on('close',()=>stream.destroy());stream.on('error',()=>res.destroy());stream.pipe(res)
 }catch{if(!res.headersSent)send(400,{});else res.destroy()}
}).listen(admin?port+1:port,bind)
}
listen(true);listen(false)
setInterval(()=>{if(directUrl&&!directUrl.includes('['+address()+']'))stopDirect()},15000)
if(process.argv[3]){
 update()
 setInterval(update,90000)
 setInterval(()=>{if(syncing)load()},10000)
}
