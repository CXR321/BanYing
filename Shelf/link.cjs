const fs=require('fs'),tls=require('tls'),{execFile}=require('child_process'),run=require('util').promisify(execFile),{once}=require('events'),readline=require('readline')
module.exports=function link(token,port,update){
 const cert=fs.readFileSync('work/shelf.der')
 let control,data,ack,peer='',last=0
 function close(){control?.destroy();data?.destroy();update(false)}
 async function discover(){
 try{
 const opts={windowsHide:true,maxBuffer:8e6}
 const tasks=(await run('tasklist.exe',['/FO','CSV','/NH','/FI','IMAGENAME eq PICO Streaming Service.exe'],opts)).stdout
 const ids=new Set([...tasks.matchAll(/"PICO Streaming Service.exe","(\d+)"/gi)].map(m=>m[1]))
 const lines=ids.size?(await run('netstat.exe',['-ano','-p','tcp'],opts)).stdout.split('\n'):[]
 const hosts=lines.map(l=>l.trim().split(/\s+/)).filter(a=>ids.has(a[4])&&a[3]==='ESTABLISHED'&&!a[2].startsWith('127.')).map(a=>a[2].split(':')[0])
 if(!hosts.includes(peer)){
 if(Date.now()-last>12000)close()
 peer=hosts[0]
 }else last=Date.now()
 if(peer){
 if(!control||control.destroyed)control=dial(peer,'api')
 if(!data||data.destroyed)data=dial(peer,'file')
 }
 }catch(e){console.error(e.message)}
 setTimeout(discover,4500)
 }
 function dial(host,mode){
 const socket=tls.connect({host,port:38752,rejectUnauthorized:false},()=>{
 if(!socket.getPeerCertificate().raw?.equals(cert))return socket.destroy()
 socket.setTimeout(0)
 socket.write(token+' '+mode+'\n')
 })
 socket.setTimeout(4000,()=>socket.destroy())
 socket.setKeepAlive(true,8000)
 socket.on('error',()=>{})
 socket.on('close',()=>{if(socket===control)update(false);if(socket===data&&ack)ack(Error('连接中断，请重试'))})
 const reader=readline.createInterface({input:socket})
 reader.on('error',()=>{})
 reader.on('line',async line=>{
 try{
 const m=JSON.parse(line)
 if(m.ready){socket.readyForApp=true;return}
 if(!socket.readyForApp)return socket.destroy()
 if(mode==='file'){if(ack)ack(m.ok?null:Error(m.error||'写入失败'));return}
 const reply=update(true,m)
 let buf=reply?Buffer.from(JSON.stringify(reply)):Buffer.alloc(0)
 if(m.url!=='ping'){
 if(!/^\/(danmaku|list|state|sync|add|cancel|img\/[0-9a-f]+)(\?|$)/i.test(m.url))throw Error('bad path')
 const res=await fetch('http://127.0.0.1:'+port+m.url,{method:m.post?'POST':'GET',headers:{'x-shelf':token}})
 if(res.ok)buf=Buffer.from(await res.arrayBuffer())
 }
 const len=Buffer.alloc(4);len.writeUInt32BE(buf.length);socket.write(len);socket.write(buf)
 }catch(e){socket.destroy()}
 })
 return socket
 }
 discover()
 return async function transfer(j,file,name){
 const size=fs.statSync(file).size
 for(let i=0;i<20&&!data?.readyForApp;i++)await new Promise(r=>setTimeout(r,300))
 const s=data
 if(!s?.readyForApp||s.destroyed)throw Error('请打开头显番映后重试')
 let n=0
 const result=new Promise(resolve=>{ack=resolve})
 try{
 s.write(JSON.stringify({name,size})+'\n')
 for await(const chunk of fs.createReadStream(file,{highWaterMark:262144})){
 if(j.cancel||s.destroyed)throw Error('传输中断')
 if(!s.write(chunk))await Promise.race([once(s,'drain'),result.then(()=>{throw Error('接收中断')})])
 n+=chunk.length;j.note='传输 '+Math.floor(100*n/size)+'%'
 }
 if(n!==size)throw Error('源文件已改变')
 const timer=setTimeout(()=>s.destroy(),30000)
 const err=await result;clearTimeout(timer);if(err)throw err
 }catch(e){s.destroy();throw e}finally{ack=null}
 }
}
