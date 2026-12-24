const fs=require('fs'),os=require('os'),path=require('path'),assert=require('assert/strict'),{spawn,execFileSync}=require('child_process')
const dir=fs.mkdtempSync(path.join(os.tmpdir(),'labels-')),server=path.join(__dirname,'server.cjs')
fs.mkdirSync(path.join(dir,'clips'))
fs.writeFileSync(path.join(dir,'rows.json'),'[{"key":"123","x":2,"y":4,"a":1}]')
fs.writeFileSync(path.join(dir,'clips','123.mp4'),'dummy')
const cmd=(...args)=>execFileSync(process.execPath,[server,dir,...args],{encoding:'utf8'}).trim()
const proc=spawn(process.execPath,[server,dir],{env:{...process.env,PORT:'39453'}})
setTimeout(async()=>{
 try{
 const url='http://127.0.0.1:39453'
 const login=await fetch(url+'/list');assert.equal((await login.json()).admin,false)
 const headers={cookie:login.headers.get('set-cookie').split(';')[0],'X-Label':'1'}
 for(const label of ['no','still','bad']){
 const r=await fetch(url+'/vote',{method:'POST',headers,body:JSON.stringify({id:'123',label,reason:''})})
 assert.equal(r.status,label==='bad'?400:200)
 }
 cmd('export')
 const data=JSON.parse(fs.readFileSync(path.join(dir,'labels.jsonl'),'utf8'))
 assert.equal(data.votes.length,1);assert.equal(data.votes[0].label,'still')
 assert.equal((await fetch(url+'/manage',{headers,method:'POST'})).status,404)
 assert.equal((await (await fetch(url+'/list')).json()).votes.length,0)
 const local='http://127.0.0.1:39454'
 const summary=await (await fetch(local+'/list')).json()
 assert.equal(summary.episodes[0].people,1)
 assert.equal(summary.episodes[0].covered,1)
 const set=cmd=>fetch(local+'/manage',{method:'POST',headers:{...headers,'X-Command':cmd,'X-Video':'m0'}})
 await set('close')
 assert.equal((await (await fetch(url+'/list',{headers})).json()).episodes.length,0)
 assert.equal((await fetch(url+'/clip/123',{headers})).status,404)
 assert.equal((await fetch(url+'/vote',{method:'POST',headers,body:JSON.stringify({id:'123',label:'no',reason:''})})).status,410)
 await set('open')
 assert.equal((await (await fetch(url+'/list',{headers})).json()).episodes[0].mine,1)
 console.log('vote, revise, reject, export, separation OK')
 }finally{proc.kill()}
},800)
