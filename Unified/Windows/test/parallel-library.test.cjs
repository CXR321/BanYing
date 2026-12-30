const test=require('node:test'),assert=require('node:assert/strict')
const fs=require('node:fs'),path=require('node:path'),vm=require('node:vm')
const source=fs.readFileSync(path.join(__dirname,'../../app/src/main/assets/home.html'),'utf8').split('<script>')[1].split('if(cache.length){paired=true;group([])}')[0]
function screen(rows,room=false){
 const el={addEventListener(){},close(){},classList:{add(){}}}
 const app={},res={}
 const ctx=vm.createContext({window:el,localStorage:{getItem(){},setItem(k,v){this[k]=v}},document:{body:el,documentElement:el,getElementById:id=>({app,res,dlg:el})[id]},setInterval(){},scrollTo(){},rows,__HOST__:true,__FILM__:0,__PICK__:room,__SIDE__:room})
 const run=code=>vm.runInContext(code,ctx)
 run(source)
 run('online=true;paired=true;checking=false;cache=rows;group([])')
 return {app,res,run,ctx}
}
function row(id,number,extra={}){
 return {id,aid:'13',eid:5,name:'Show',title:'Older title',ep:'第5话',desktopSeen:true,seenAt:1500,watched:9,episodeTotal:9,anilist:123,duration:1400,dm:1,sec:0,source:'PICO',
 banying:{aid:'13',title:'Independent',air:20241012,ep:'第'+number+'话',episodeNo:number,aliases:'Alias',anilist:456,...extra}}
}
for(const room of [true,false])test('parallel tabs preserve source IDs, episode counts, staff IDs and queues / room='+room,()=>{
 const rows=[{...row('a',1),sec:375,played:50},row('b',1),{...row('c',2),sec:1290},row('d',3,{special:true,specialKey:'SP'}),row('e',4,{special:true,specialKey:'SP'}),{id:'z',name:'Unknown'}]
 const {app,res,run}=screen(rows,room)
 assert.match(app.innerHTML,/媒体库 · 番映/)
 assert.equal(run('navigateTab(1);data.length'),2)
 assert.equal(run('navigateTab(6);data.length'),1)
 assert.equal(run('progress(data[0])'),'1/2')
 assert.equal(run('data[0].episodes.length'),3)
 assert.equal(run('data[0].eps[0].dm'),1)
 assert.equal(run('castLocalIndex({id:456})'),0)
 assert.equal(run('castLocalIndex({id:123})'),-1)
 run('find("alias")')
 assert.match(res.innerHTML,/Independent/)
 assert.equal(run('args(0,0).sec'),375)
 assert.equal(run('let q;act=(cmd,args)=>q=args.queue;confirmPlay(0,0);JSON.parse(q)[0][0]'),'c')
 assert.equal(run('navigateTab(5);quarter(data[0])'),202410)
 assert.equal(run('back();data[0].name'),'Independent')
 assert.equal(run('favorites.add(data[0].key);navigateTab(3);data.some(g=>favorites.has(g.key))'),true)
 assert.equal(run('navigateTab(1);data.find(g=>g.key==="13").name'),'Older title')
 assert.equal(rows[0].eid,5)
})
test('old server keeps the original library available',()=>{
 const {app,run}=screen([{id:'z',name:'Unknown'}])
 run('navigateTab(6)')
 assert.match(app.innerHTML,/请更新电脑/)
 assert.equal(run('navigateTab(1);data[0].name'),'Unknown')
})
for(const room of [true,false])test('desktop completion survives a rewatch and counts versions once / room='+room,()=>{
 const episode=(id,n,fields)=>({...row(id,n,{anilist:123}),eid:100+n,ep:'第'+n+'话',episodeTotal:2,watched:1,...fields})
 const rows=[episode('a',1,{sec:302}),episode('b',1,{sec:73}),episode('c',2,{desktopSeen:false,seenAt:0})]
 const {run}=screen(rows,room)
 assert.equal(run('navigateTab(6);progress(data[0])'),'1/2')
 assert.equal(run('data[0].episodes[0].seen'),true)
 assert.equal(run('args(0,0).sec'),302)
 assert.equal(run('args(0,1).sec'),73)
 assert.equal(run('rows[2].headsetSeen=true;group([]);progress(data[0])'),'2/2 ✓')
 assert.equal(run('navigateTab(1);progress(data[0])'),'2/2 ✓')
})
test('partial season uses desktop summary but does not mark a particular unplayed episode',()=>{
 const {run}=screen([{...row('one',1,{anilist:123}),episodeTotal:22,watched:19,desktopSeen:false,seenAt:0}])
 assert.equal(run('navigateTab(6);progress(data[0])'),'19/22')
 assert.equal(run('data[0].episodes[0].seen'),false)
})
test('split seasons do not inherit whole-series totals and bonus files stay available',()=>{
 const {run}=screen([row('a',1,{anilist:123}),{...row('b',2,{anilist:123,aid:'other'}),eid:7},
  {...row('bonus',10,{anilist:123}),eid:8,special:true,ep:'S1 番外'}])
 assert.equal(run('navigateTab(6);data.every(g=>progress(g)==="1/1 ✓")'),true)
 assert.equal(run('data.flatMap(g=>g.eps).some(x=>x.special&&x.id==="bonus")'),true)
})

for(const room of [true,false])test('finished last respects missing files, rewatches, extras and download order / room='+room,()=>{
 const file=(id,watched,downloaded)=>({...row(id,1,{aid:id,anilist:123}),aid:id,episodeTotal:12,watched,downloaded,sec:200})
 const rows=[file('done',12,90),file('partial',1,80),file('new',0,99),file('old',12,70),
  {...file('new',0,99),id:'second',eid:6,ep:'第6话',banying:{aid:'new',title:'new',episodeNo:2,anilist:123}},
  {...file('done',12,50),id:'bonus',eid:66,special:true,desktopSeen:false,seenAt:0,banying:{aid:'done',title:'done',special:true,anilist:123}}]
 const {app,run}=screen(rows,room)
 run('toggleOrder()')
 for(const tab of [1,6]){
  run('navigateTab('+tab+');toggleFinishedLast()')
  assert.match(app.innerHTML,/看完置后 ✓/)
  assert.equal(run("localStorage.finishedLast"),'1')
  const keys=()=>run("Array.from(document.getElementById('app').innerHTML.split('id=\"libraryGrid\"')[1].matchAll(/detail\\((\\d+)\\)/g),m=>data[m[1]].key.replace('banying:','')).join()")
  assert.equal(keys(),'new,done,partial,old')
  run('toggleFinishedLast()')
  assert.equal(keys(),'new,done,partial,old')
 }
})
test('unknown length is not finished solely because the only local file was seen',()=>{
 const {run}=screen([row('one',1)])
 assert.equal(run('navigateTab(6);seriesProgress(data[0]).finished'),false)
})

test('a lone special keeps matching season history without marking the special seen',()=>{
 const extra={...row('sp',0,{special:true,anilist:123}),special:true,desktopSeen:false,seenAt:0}
 const {run}=screen([extra])
 assert.equal(run('navigateTab(6);progress(data[0])'),'9/9 ✓')
 assert.equal(run('data[0].episodes[0].seen'),false)
 assert.equal(run('rows[0].banying.anilist=333;group([]);seriesProgress(data[0]).finished'),false)
})

test('one retained episode sorts last without changing history, including duplicate versions',()=>{
 const file=(id,total)=>({...row(id,1,{aid:id,anilist:123}),aid:id,episodeTotal:total,watched:0,desktopSeen:false,seenAt:0})
 const single=file('dropped',12)
 const {run}=screen([single,{...single,id:'duplicate'},file('movie',1),file('unknown',0)])
 for(const tab of [1,6]){
  run('navigateTab('+tab+')')
  assert.equal(run("unfinishedFirst([0,1,2]).map(i=>data[i].eps[0].id).at(-1)"),'dropped')
  assert.equal(run("progress(data.find(g=>g.eps.length===2))"),'0/12')
  assert.equal(run("data.some(g=>seriesProgress(g).finished)"),false)
  assert.equal(run("data.filter(g=>seriesProgress(g).singleKept).length"),1)
 }
})

test('room auto-share is quiet, respects opt-out and excludes unrecognized files',async()=>{
 const {run,ctx}=screen([row('a',1),{...row('private',2),aid:'folder-hidden'}],true)
 const calls=[]
 Object.assign(ctx,{URLSearchParams,AbortSignal,fetch:async url=>{
  const p=new URL(url,'https://example.invalid').searchParams
  calls.push(p)
  return {ok:true,json:async()=>({token:'test',sharing:1})}
 }})
 run('autoShelf(originalLibrary,true)')
 await new Promise(resolve=>setImmediate(resolve))
 assert.deepEqual(calls.map(x=>x.get('mode')),['begin','append','finish'])
 const rows=JSON.parse(calls[1].get('rows'))
 assert.equal(rows.length,1)
 assert.equal(rows[0][3],'a')
 assert.equal(rows[0][7],true)
 assert.equal(run('shelfCount'),1)
 run('autoShelf(originalLibrary,true);rememberShelf(false);shelfCount=0;autoShelf(originalLibrary,true)')
 assert.equal(run('localStorage.autoShelf'),'0')
 assert.equal(calls.length,3)
})
