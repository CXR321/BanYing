const test=require('node:test'),assert=require('node:assert/strict')
const fs=require('node:fs'),os=require('node:os'),path=require('node:path')
const {desktopCounts}=require('../folders.cjs')
test('pending headset completion counts only once, with no false cloud receipt',()=>{
 const cwd=process.cwd(),dir=fs.mkdtempSync(path.join(os.tmpdir(),'banying-progress-'))
 try{
  process.chdir(dir);fs.mkdirSync('work')
  const history=require('../history.cjs')
  const rows=desktopCounts([1,2,2,3].map((eid,i)=>({id:String(i).padStart(36,'0'),aid:'1',eid,episodeTotal:3,watched:1,seenAt:eid===1?100:0,duration:1000,played:1,src:[]})))
  const at=Date.now()
  history.ingest({[rows[1].id]:{at,sec:930,total:1000}},rows)
  const list=history.catalog(rows)
  assert.deepEqual(list.map(x=>x.watched),[2,2,2,2])
  assert.equal(list[1].played,at)
  assert.equal(list[1].cloudHistory,'unconfirmed')
  assert.equal(list[2].headsetSeen,true)
  assert.equal(list[2].sec,0)
  assert.equal(rows[1].watched,1)
  assert.equal(history.changes(rows,at-1).length,4)
  assert.equal(history.changes(rows,at).length,0)
 }finally{process.chdir(cwd);fs.rmSync(dir,{recursive:true,force:true})}
})
test('a late update for another file advances the cursor and rewatch keeps completion',()=>{
 const cwd=process.cwd(),dir=fs.mkdtempSync(path.join(os.tmpdir(),'by-order-'))
 try{
  process.chdir(dir);fs.mkdirSync('work')
  delete require.cache[require.resolve('../history.cjs')]
  const h=require('../history.cjs'),at=Date.now()
  const rows=[1,2].map(i=>({id:String(i).padStart(36,'0'),aid:String(i),duration:100,played:0,src:[],plain:true}))
  const put=(i,t,sec)=>h.ingest({[rows[i].id]:{at:t,sec,total:100}},rows)
  put(0,at,95);put(1,at-2000,45)
  assert.ok(h.revision>at)
  assert.equal(h.changes(rows,at)[0].sec,45)
  put(0,at+1,15)
  assert.equal(h.catalog(rows)[0].sec,15)
  assert.equal(h.catalog(rows)[0].fileCompleted,true)
 }finally{process.chdir(cwd);fs.rmSync(dir,{recursive:true,force:true})}
})
