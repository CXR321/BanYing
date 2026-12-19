const fs=require('fs'),tls=require('tls'),{execFile}=require('child_process'),run=require('util').promisify(execFile),{once}=require('events'),readline=require('readline')
module.exports=function link(token,port,update,readBlock){
 const {candidates}=require('./pair.cjs'),saved=JSON.parse(fs.readFileSync('work/peer.json','utf8')),cert=Buffer.from(saved.cert,'base64')
 let reconnectUntil=0,control,data,stream,ack,peer='',n=0
 async function discover(){
 try{
 if(!control?.readyForApp && (!control || control.destroyed) && Date.now()>=reconnectUntil){const ips=[...new Set([saved.ip,...candidates()])];const ip=ips[n++%ips.length];if(ip!==peer){control?.destroy();stream?.destroy();data?.destroy();peer=ip}}
 if(peer){
 if(!control||control.destroyed)control=dial(peer,'api')
 if(!stream||stream.destroyed)stream=dial(peer,'stream')
 if(!data||data.destroyed)data=dial(peer,'file')
 }
 }catch(e){console.error(e.message)}
 setTimeout(discover,control?.readyForApp?1500:650)
 }
 function dial(host,mode){
 const socket=tls.connect({host,port:38752,rejectUnauthorized:false},()=>{
 if(!socket.getPeerCertificate().raw?.equals(cert))return socket.destroy()
 socket.setTimeout(mode==="api"?45000:0)
 socket.write(token+' '+mode+'\n')
 })
 socket.setTimeout(4000,()=>socket.destroy())
 socket.setKeepAlive(true,8000)
 socket.on('error',()=>{})
 socket.on('close',()=>{if(socket===control){if(socket.readyForApp)reconnectUntil=Date.now()+12000;socket.readyForApp=false;update(false)};if(socket===data&&ack)ack(Error('连接中断，请重试'))})
 const reader=readline.createInterface({input:socket})
 reader.on('error',()=>{})
 reader.on('line',async line=>{
 try{
 const m=JSON.parse(line)
 if(m.ready){socket.readyForApp=true;return}
 if(!socket.readyForApp)return socket.destroy()
 if(mode==='stream'){
 const block=await readBlock(m)
 const len=Buffer.alloc(4);len.writeUInt32BE(block.length)
 socket.write(len);socket.write(block);return
 }
 if(mode==='file'){if(ack)ack(m.ok?null:Error(m.error||'写入失败'));return}
 const reply=update(true,m)
 let buf=reply?Buffer.from(JSON.stringify(reply)):Buffer.alloc(0)
 if(m.url!=='ping'){
 if(!/^\/(subtitle|danmaku|list|state|sync|cloud|add|cancel|img\/[0-9a-f]+)(\?|$)/i.test(m.url))throw Error('bad path')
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
