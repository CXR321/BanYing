'use strict'
const tls=require('node:tls'),fs=require('node:fs'),crypto=require('node:crypto'),net=require('node:net')
const {execFileSync}=require('node:child_process'),{createInterface}=require('node:readline')
function candidates(){try{
 const exec=(cmd,args)=>execFileSync(process.env.SystemRoot+'\\System32\\'+cmd,args,{windowsHide:true,maxBuffer:8e6}).toString()
 const tasks=exec('tasklist.exe',['/FO','CSV','/NH','/FI','IMAGENAME eq PICO Streaming Service.exe'])
 const ids=new Set([...tasks.matchAll(/"PICO Streaming Service.exe","(\d+)"/gi)].map(m=>m[1]))
 return [...new Set(exec('netstat.exe',['-ano','-p','tcp']).split('\n').map(s=>s.trim().split(/\s+/)).filter(a=>ids.has(a[4])&&a[3]==='ESTABLISHED').map(a=>a[2].split(':')[0]).filter(local))]
}catch{return []}}

function local(ip){return net.isIPv4(ip)&&/^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(ip)}
module.exports={candidates,local}
const sha=x=>crypto.createHash('sha256').update(x).digest('hex')
async function pair(ip){
 const socket=tls.connect({host:ip,port:38753,rejectUnauthorized:false,minVersion:'TLSv1.2'})
 socket.setTimeout(5500,()=>socket.destroy(Error('timeout')))
 socket.on('error',()=>{})
 try{
  await require('node:events').once(socket,'secureConnect')
  const cert=socket.getPeerCertificate().raw
  const r=createInterface({input:socket})[Symbol.asyncIterator]()
  const next=async()=>String((await r.next()).value)
  const hello='BY1 '+crypto.randomBytes(32).toString('hex')
  socket.write(hello+'\n')
  const nonce=await next()
  if(!/^[0-9a-f]{64}$/.test(nonce))throw Error('nonce')
  socket.setTimeout(95000)
  const code=sha(sha(cert)+hello+nonce).slice(0,8).toUpperCase()
  console.log('CODE '+code)
  socket.write('confirm\n')
  const answer=createInterface({input:process.stdin})
  const accepted=await Promise.race([answer[Symbol.asyncIterator]().next(),new Promise(resolve=>setTimeout(()=>resolve({}),89000).unref())])
  answer.close()
  if(accepted.value!=='yes')throw Error('cancel')
  const key=await next()
  if(!/^[a-f0-9]{64}$/.test(key))throw Error('key')
  fs.writeFileSync('work/peer.tmp',JSON.stringify({key,cert:cert.toString('base64'),ip}))
  socket.write('saved\n')
  if(await next()!=='ok')throw Error('ack')
  fs.renameSync('work/peer.tmp','work/peer.json')
  console.log('OK')
 }finally{socket.destroy()}
}
if(require.main===module)(async()=>{
 const ips=process.argv[2]?[process.argv[2]].filter(local):candidates()
 for(const ip of ips)try{await pair(ip);return process.exit(0)}catch(e){if(e.message==='cancel')break}
 process.exit(1)
})().catch(()=>process.exit(1))
