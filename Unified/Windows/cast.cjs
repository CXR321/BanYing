// Serve short polling requests so AniList latency never blocks playback controls.
const jobs=new Map()
const fields='id coverImage{medium} title{native romaji english} startDate{year month day}'
module.exports=function cast(params){
 const kind=params.get('cast'),value=params.get('value'),page=Number(params.get('page'))
 if(!value||value.length>120||!Number.isInteger(page)||page<1||page>60||kind!=='search'&&!/^[1-9][0-9]{0,7}$/.test(value))return {error:'invalid'}
 const query={
  search:'Page(perPage:8){media(type:ANIME,search:'+JSON.stringify(value)+',isAdult:false){'+fields+'}}',
  cast:'Media(id:'+value+',type:ANIME){'+fields+' characters(page:'+page+',perPage:30,sort:[ROLE,RELEVANCE]){pageInfo{hasNextPage} edges{node{image{medium} name{native full}} voiceActors(language:JAPANESE){id name{native full}}}}}',
  crew:'Media(id:'+value+',type:ANIME){'+fields+' staff(page:'+page+',perPage:50,sort:RELEVANCE){pageInfo{hasNextPage} edges{role node{id name{native full}}}}}',
  works:'Staff(id:'+value+'){staffMedia(type:ANIME,page:'+page+',perPage:50,sort:START_DATE_DESC){pageInfo{hasNextPage} edges{staffRole node{'+fields+' type isAdult}}}}',
  staff:'Staff(id:'+value+'){characterMedia(page:'+page+',perPage:40,sort:START_DATE_DESC){pageInfo{hasNextPage} edges{characters{name{native full}} node{'+fields+' type isAdult}}}}'
 }[kind]
 if(typeof query!=='string'||!['search','cast','staff','crew','works'].includes(kind))return {error:'invalid'}
 const old=jobs.get(query)
 if(old&&old.expires>Date.now())return old.result
 if([...jobs.values()].filter(x=>x.result.pending).length>=4)return {error:'busy'}
 if(jobs.size>=96)jobs.delete(jobs.keys().next().value)
 const job={expires:Date.now()+15000,result:{pending:true}}
 jobs.set(query,job)
 fetch('https://graphql.anilist.co',{method:'POST',redirect:'error',signal:AbortSignal.timeout(8500),
  headers:{'Content-Type':'application/json','Accept':'application/json'},body:JSON.stringify({query:'{'+query+'}'})})
 .then(async r=>{
  if(!r.ok){job.result={error:String(r.status)};return}
  const data=(await r.json()).data
  if(!data||!Object.values(data)[0])throw Error('no data')
  job.result={data};job.expires=Date.now()+86400000
 }).catch(()=>{job.result={error:'network'}})
 return job.result
}
