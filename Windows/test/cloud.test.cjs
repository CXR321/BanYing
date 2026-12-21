const {test}=require('node:test')
const assert=require('node:assert/strict')
const {submitViewing}=require('../player.cjs')
const idle={Playing:false,Duration:0}
const match={EpisodeId:'1234',Seekable:true,Duration:1451000}
const other={...match,EpisodeId:111}
async function simulate(states,ack=false){
 const actions=[]
 const request=async path=>{
  if(path==='current/video')return {json:async()=>states.length===1?states[0]:states.shift()}
  actions.push(path)
 }
 const status=await submitViewing(null,{eid:1234,duration:1451,sec:1451,id:'file'},request,()=>ack,async()=>{})
 return {status,actions}
}
test('does not touch a loaded or paused film',async()=>{
 assert.deepEqual(await simulate([match]),{status:'busy',actions:[]})
})
test('neither seek nor stop a different episode',async()=>{
 assert.deepEqual(await simulate([idle,other]),{status:'mismatch',actions:['load/id/file']})
})
test('wait for receipt and preserve a margin before autoplay',async()=>{
 assert.deepEqual(await simulate([idle,match],true),{status:'ack',actions:['load/id/file','control/seek/1431000','control/stop']})
})
test('never turn a local seek into a server acknowledgement',async()=>{
 assert.equal((await simulate([idle,match])).status,'unconfirmed')
})
test('let the user take over when the episode changes',async()=>{
 assert.deepEqual(await simulate([idle,match,other]),{status:'changed',actions:['load/id/file','control/seek/1431000']})
})
