const fs=require('node:fs'),path=require('node:path'),http=require('node:http')
const {DatabaseSync}=require('node:sqlite'),{randomBytes}=require('node:crypto'),{spawn}=require('node:child_process')
const root=path.resolve(process.argv[2]),port=Number(process.env.PORT||39148)
const db=new DatabaseSync(path.join(root,'labels.sqlite'))
db.exec('CREATE TABLE IF NOT EXISTS votes(person TEXT,clip TEXT,label TEXT,reason TEXT,stamp INTEGER, PRIMARY KEY(person,clip))')
let clips=new Map(),rows=[],tunnel=null,url='',status='',syncing=false
function load(){
 const read=name=>JSON.parse(fs.readFileSync(path.join(root,name),'utf8').replace(/^\uFEFF/,''))
 rows=(fs.existsSync(path.join(root,'recent.json'))?read('recent.json'):[]).concat(read('rows.json')).sort((a,b)=>(b.played||0)-(a.played||0)||a.x-b.x)
 clips=new Map()
 for(const r of rows){
  if(!/^[0-9-]+$/.test(r.key)||!fs.existsSync(path.join(root,'clips',r.key+'.mp4')))continue
  clips.set(r.key,{id:r.key,start:r.x-r.a,end:r.y-r.a,series:r.series||'早期样本 · '+(1+r.ep)})
 }
}
load()
function exportData(){
 const votes=db.prepare('SELECT * FROM votes').all()
 fs.writeFileSync(path.join(root,'labels.jsonl'),[...clips.keys()].map(k=>JSON.stringify({key:k,candidates:rows.filter(r=>r.key===k),votes:votes.filter(v=>v.clip===k)})).join('\n'))
}
if(process.argv[3]==='export'){exportData();process.exit()}
function share(){
 if(tunnel)return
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
 child.on('close',()=>{if(tunnel===child){tunnel=null;url='';status='外网已断开，请重试'}})
}
function update(){
 if(syncing)return
 syncing=true;status='正在提取最近观看的镜头…'
 const child=spawn(process.execPath,[path.join(__dirname,'recent.cjs'),root,process.argv[3]||''],{windowsHide:true,stdio:'ignore'})
 child.on('close',code=>{
  syncing=false;const n=clips.size
  load();status=code?'更新失败，请检查电脑片库与插帧组件':'新增 '+(clips.size-n)+' 段，刷新页面查看'
 })
}
function listen(admin){
 http.createServer(async(req,res)=>{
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
   case 'start':share();break
   case 'stop':tunnel?.kill();tunnel=null;url='';status='分享已关闭';break
   case 'recent':update();break
   case 'export':exportData();status='已导出至 '+path.join(root,'labels.jsonl');break
  }
  return send(200,{url,active:!!tunnel,status,syncing,total:db.prepare('SELECT count(*) AS n FROM votes').get().n})
 }
 let who=admin?'本机':/(?:^|; *)annotator=([a-f0-9]{32})/.exec(req.headers.cookie||'')?.[1]
 if(!who){
  if(req.url!=='/list')return send(403,{})
  who=randomBytes(16).toString('hex')
  res.setHeader('Set-Cookie','annotator='+who+'; HttpOnly; SameSite=Strict; Path=/; Max-Age=31536000'+(req.headers['x-forwarded-proto']==='https'?'; Secure':''))
 }
 if(req.url==='/list')return send(200,{admin,clips:[...clips.values()],votes:db.prepare('SELECT clip,label,reason FROM votes WHERE person=?').all(who)})
 if(req.url==='/vote'&&req.method==='POST'&&req.headers['x-label']==='1'){
  let raw=''
  for await(const chunk of req){raw+=chunk;if(raw.length>1024)return send(413,{})}
  const {id,label,reason}=JSON.parse(raw)
  if(!clips.has(id)||!['scene','still','no','unsure'].includes(label)||typeof reason!=='string'||reason.length>120)return send(400,{})
  db.prepare('INSERT OR REPLACE INTO votes VALUES(?,?,?,?,?)').run(who,id,label,reason,Date.now())
  return send(200,{ok:true})
 }
 const id=req.url.slice(6)
 if(!req.url.startsWith('/clip/')||!clips.has(id))return send(404,{})
 const file=path.join(root,'clips',id+'.mp4'),size=fs.statSync(file).size
 const range=/^bytes=(\d+)-(\d*)$/.exec(req.headers.range||'')
 const start=Number(range?.[1]||0),end=Math.min(size-1,Number(range?.[2]||size-1))
 if(start>end)return send(416,{})
 if(range)res.setHeader('Content-Range','bytes '+start+'-'+end+'/'+size)
 res.writeHead(range?206:200,{'Content-Type':'video/mp4','Accept-Ranges':'bytes','Content-Length':end-start+1})
 const stream=fs.createReadStream(file,{start,end})
 res.on('close',()=>stream.destroy());stream.on('error',()=>res.destroy());stream.pipe(res)
 }catch{if(!res.headersSent)send(400,{});else res.destroy()}
}).listen(admin?port+1:port,'127.0.0.1')
}
listen(true);listen(false)
