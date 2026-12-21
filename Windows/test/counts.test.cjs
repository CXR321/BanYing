const test=require('node:test'),assert=require('node:assert/strict')
const {desktopCounts}=require('../folders.cjs')
test('desktop summary uses unique regular episode evidence, before PICO resume merge',()=>{
 const rows=Array.from({length:22},(_,i)=>({aid:'series',eid:i+1,episodeTotal:22,watched:13,seenAt:i<12||i>=15&&i<18?1000:null,pos:i>=12&&i<15?.93:0}))
 rows.push({...rows[0]},{...rows[0],eid:99,special:true})
 desktopCounts(rows)
 assert.ok(rows.every(x=>x.watched===18))
 assert.equal(rows[18].desktopSeen,false)
 assert.equal(rows[22].desktopSeen,true)
 assert.equal(rows[23].desktopSeen,false)
})
test('does not infer skipped episodes or lose desktop count for missing files',()=>{
 const a={aid:'a',eid:19,pos:.9},b={aid:'b',eid:18,pos:.89,watched:7}
 desktopCounts([a,b])
 assert.equal(a.watched,1)
 assert.equal(b.watched,7)
})
