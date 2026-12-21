const test=require('node:test'),assert=require('node:assert/strict')
const fs=require('node:fs'),path=require('node:path'),vm=require('node:vm')
const html=fs.readFileSync(path.join(__dirname,'../../app/src/main/assets/home.html'),'utf8')
new vm.Script(html.split('<script>')[1].split('</script>')[0])
const ui=vm.createContext({})
vm.runInContext(html.slice(html.indexOf('function episodeKey'),html.indexOf('const normalize=')),ui)
test('one episode across versions, shared watched but independent resume and queue',()=>{
 const eps=[
  {id:'a',eid:101,ep:'第01话 A',desktopSeen:false,watched:2,episodeTotal:2},
  {id:'b',eid:101,ep:'第1话 A',desktopSeen:true,played:12,sec:77},
  {id:'c',eid:102,ep:'第2话 B',desktopSeen:false},
  {id:'d',eid:102,ep:'第2话 B',desktopSeen:false,num:2},
  {id:'extra',eid:103,ep:'SP',special:true,desktopSeen:true}
 ]
 const g={eps},groups=ui.episodeGroups(g)
 assert.equal(groups.length,3)
 assert.equal(groups[0].index,1)
 assert.equal(groups[0].seen,true)
 assert.equal(ui.progress(g),'1/2')
 assert.equal(ui.episodeGroups(g,false,0)[0].index,0)
 assert.equal(eps[0].sec,undefined)
 for(const j of [0,1])assert.deepEqual(Array.from(ui.nextEpisodes(g,j,false),e=>e.id),['d','extra'])
 eps[0].num=1
 assert.equal(ui.episodeGroups(g,true)[0].seen,true)
 assert.equal(ui.episodeGroups(g,true)[0].versions.length,1)
 assert.deepEqual(Array.from(ui.nextEpisodes(g,0,true),e=>e.id),['d'])
})
test('missing totals use unique episode numbers, not special episodes or files',()=>{
 const eps=[{id:'a',ep:'第1话',finished:true},{id:'b',ep:'第01话'},{id:'c',ep:'第2话'},{id:'d',ep:'第1话',special:true}]
 assert.equal(ui.progress({eps}),'1/2')
 assert.equal(ui.episodeGroups({eps})[0].headset,true)
})
test('unmatched files remain separate even if the provider uses a sentinel ID',()=>{
 const eps=['a','b'].map(id=>({aid:'folder-X',id,eid:-1,ep:'第1话'}))
 assert.equal(ui.episodeGroups({eps}).length,2)
 assert.equal(ui.progress({eps}),'2 个文件')
})
test('partial library preserves history for unavailable episodes',()=>{
 assert.equal(ui.progress({eps:[{id:'a',eid:1,episodeTotal:22,watched:18,desktopSeen:true}]}),'18/22')
})
