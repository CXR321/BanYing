const test=require('node:test'),assert=require('node:assert/strict')
const fs=require('node:fs'),path=require('node:path'),vm=require('node:vm')
const source=fs.readFileSync(path.join(__dirname,'../../app/src/main/assets/home.html'),'utf8').split('<script>')[1].split('if(cache.length){paired=true;group([])}')[0]
function screen(rows,room=false){
 const el={addEventListener(){},close(){},classList:{add(){}}}
 const app={},res={}
 const ctx=vm.createContext({window:el,localStorage:{getItem(){}},document:{body:el,documentElement:el,getElementById:id=>({app,res,dlg:el})[id]},setInterval(){},scrollTo(){},rows,__HOST__:true,__FILM__:0,__PICK__:room,__SIDE__:room})
 const run=code=>vm.runInContext(code,ctx)
 run(source)
 run('online=true;paired=true;checking=false;cache=rows;group([])')
 return {app,res,run}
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
