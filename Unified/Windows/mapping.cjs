'use strict'
const fs=require('node:fs'),path=require('node:path'),z=require('node:zlib')
const {createHash}=require('node:crypto')
const key=s=>String(s||'').normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}+♭]/gu,'')
const read=f=>JSON.parse(z.gunzipSync(fs.readFileSync(path.join(__dirname,f)))).rows
let table,calendarIds
function load(){
 const byId=new Map(),names=new Map()
 function add(item,name,strong){
  const k=key(name)
  if(!k||k.length>120)return
  let map=names.get(k)
  if(!map)names.set(k,map=new Map())
  map.set(item,strong||map.get(item)||false)
 }
 for(const [id,bgm,type,air,jp,cn,...aliases] of read('calendar.gz')){
  const item={id,bgm,type,air,jp,cn,translations:aliases,year:Math.floor(air/10000)}
  if(id)byId.set(id,item)
  add(item,jp,true);add(item,cn,true)
  for(const n of aliases)add(item,n,false)
 }
 for(const [id,type,year,episodes,en,...aliases] of read('aliases.gz')){
  // Older calendar entries can lack an AniList ID. Join only a unique
  // same-year film whose full native title appears in the alias index.
  let item=byId.get(id)
  if(!item&&type==='MOVIE'&&year){
   const candidates=new Set()
   for(const n of [en,...aliases])for(const c of names.get(key(n))?.keys()||[]){
    if(!c.id&&c.year===year&&c.type==='movie'&&key(c.jp)===key(n)&&key(n).length>=5)candidates.add(c)
   }
   if(candidates.size===1){item=[...candidates][0];item.id=id}
  }
  item??={id,type:type.toLowerCase(),year}
  if(type==='MOVIE')item.parts=aliases.map(key).filter(n=>n.length>=5)
  item.translations??=[]
  if(!byId.has(id))byId.set(id,item)
  item.en=en;item.episodes=episodes;item.format=type
  add(item,en,true)
  for(const n of aliases)add(item,n,false)
 }
 // The calendar entry predates the romanized release alias in aliases.gz.
 const spirit=byId.get(219548)
 if(spirit?.bgm===718694){add(spirit,'Spirit Circle',true);add(spirit,'魂環',true);spirit.translations.push('Spirit Circle','魂環')}
 calendarIds=byId
 return names
}
function lookup(title,season=1,year='',film=false){
 const names=table??=load(),base=key(title)
 if(!base)return
 const variants=season>1?[base+'s'+season,base+'season'+season,base+season+'ndseason',base+season+'rdseason',base+season+'thseason',base+'第'+season+'季',base+'第'+'零一二三四五六七八九十'[season]+'季',base+season]:[base]
 const hits=new Map()
 for(const v of variants)for(const [item,strong] of names.get(v)||[]){
  if(year&&item.year&&+year!==item.year)continue
  if(film?!(['movie','ova'].includes(item.type)||item.format==='MOVIE'||item.episodes===1&&item.type==='web'):!['tv','web','ona','ova'].includes(item.type))continue
  hits.set(item,strong||hits.get(item))
 }
 if(hits.size>1&&season===1){
  const exact=s=>String(s||'').normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}!?+]/gu,'')
  const marked=[...hits.keys()].filter(x=>[x.en,x.cn,x.jp].some(n=>exact(n)===exact(title)))
  if(marked.length===1)return marked[0]
 }
 const strong=[...hits].filter(([,s])=>s)
 if(strong.length===1)return strong[0][0]
 if(hits.size>1&&season===1&&base.length>=7){
  // Some providers attach the untranslated base name to every sequel.
  const first=[...hits.keys()].filter(x=>x.en&&!/\b(?:\d+(?:st|nd|rd|th) Season|Part \d+)\b/i.test(x.en))
  if(first.length===1&&[...hits.keys()].every(x=>x===first[0]||x.en?.startsWith(first[0].en+' ')))return first[0]
 }
 if(hits.size===1&&base.length>=3)return hits.keys().next().value
}
function filmTitle(file){
 const {extraTag,extraDir,specialDir}=require('./series.cjs')
 const folder=path.basename(path.dirname(file))
 if(extraTag?.test(path.basename(file))||extraDir?.test(folder)||specialDir?.test(folder))return
 const name=path.parse(file).name.normalize('NFKC')
 if(!/^\[[^\]]+\]/.test(name)||!/\b(?:WebRip|BD|BDRip|HEVC|1080p|2160p)\b|_1080p/i.test(name))return
 return name.replace(/^\[[^\]]+\]\s*\[([^\]]+)\]/,'$1 ').replace(/\[[^\]]*\]/g,' ').replace(/\([0-9a-f]{8}\)$/i,'').trim()
}
const imageKey=id=>createHash('sha1').update('banying-bgm-cover:'+id).digest('hex')
// Use desktop hints only for files already matched in the authorized scan.
// No transfer of provider IDs into the physical file or writeback path.
function reconcile(rows){
 const {extraTag,extraDir}=require('./series.cjs')
 const ids=new Map()
 for(const x of rows){
  const b=x.banying
  if(!b||!b.anilist||!x.anilist||+b.anilist!==+x.anilist||!(x.eid>0||x.externalEpisode>0))continue
  ids.set(+x.anilist,b)
 }
 for(const x of rows){
  if(x.localMovie||!(x.eid>0||x.externalEpisode>0)||!x.aid||!x.title||x.special)continue
  const file=path.parse(x.path)
  if(extraTag.test(file.name)||extraDir.test(path.basename(file.dir))||/(\[IV\d*\]|Music Video|Dance Version|Tea Party|Mini Anime)/i.test(file.name))continue
  const number=Number(x.ep?.match(/^第\s*(\d+)\s*[话話集]/)?.[1])
  if(!number)continue
  const xId=+x.anilist||0
  const b=x.banying
  if(!b){
   if(!/(?:\b(?:OVA|OAD|Film|Movie)\b|剧场版|劇場版)/i.test(file.name))continue
   x.banying={independent:true,aid:xId?'al-'+xId:'desktop-'+x.aid,title:x.title,
    original:x.title,episodeNo:number,fileEpisode:number,ep:x.ep,special:false}
  }else if(b.special)continue
  else if(b.anilist&&xId&&+b.anilist!==xId){
   const meta=calendarIds.get(+b.anilist),other=calendarIds.get(xId)
   if(!meta||!other||!meta.translations.some(s=>key(s).length>=10&&[other.jp,other.en,...other.translations].some(t=>key(s)===key(t))))continue
   b.anilist=xId;b.aid='al-'+xId
  }
  const v=x.banying
  const known=ids.get(xId)
  const sameId=xId&&+v.anilist===xId
  if(!sameId&&v.episodeNo!==number)continue
  if(!v.anilist&&!v.bgm&&xId){
   v.aid='al-'+xId;v.anilist=xId
   if(known?.bgm)v.bgm=known.bgm
  }
  const old=v.title
  const meta=calendarIds.get(xId)
  if(meta&&v.anilist===xId){
   if(meta.bgm)v.bgm=meta.bgm
   if(meta.air){v.air=meta.air;v.seriesYear=meta.year}
   if(meta.cn)v.title=meta.cn
   if(meta.jp)v.original=meta.jp
  }
  if(!v.bgm&&/[\u3400-\u9fff]/.test(x.title)&&!(/[\u3400-\u9fff]/.test(old)&&!known))v.title=x.title
  if(known?.bgm&&!meta?.cn)v.title=known.title
  v.aliases=[...new Set([v.aliases,old,x.title,v.original,meta?.en,...(meta?.translations||[]).slice(0,6)].filter(Boolean))].join(' ')
  if(!v.air&&+x.air>0)v.air=+x.air
  if(!v.pic&&/^(?:[a-f0-9]{32}|[a-f0-9]{40})$/i.test(x.pic))v.pic=x.pic
 }
}
function build(rows){
 table??=load()
 const shadow=rows.map(x=>({path:x.path}))
 require('./series.cjs').recognize(shadow)
 const covers=new Map(),ambiguous=new Set()
 // Only reuse a cached image when independent recognition agrees on the external ID.
 for(const x of rows)if(+x.anilist&&/^(?:[a-f0-9]{32}|[a-f0-9]{40})$/i.test(x.pic)){
  if(covers.has(+x.anilist)&&covers.get(+x.anilist)!==x.pic)ambiguous.add(+x.anilist)
  covers.set(+x.anilist,x.pic)
 }
 const groups=new Map(),files=new WeakMap()
 for(let i=0;i<shadow.length;i++){
  const b=shadow[i],row=rows[i]
  delete row.banying
  if(row.localMovie){
   const m=row.localMovie
   row.banying={aid:m.aid,title:m.title,original:m.original,aliases:row.name,seriesYear:m.year,
    air:m.year*10000,independent:true,ep:'正片',episodeNo:1,episodeTotal:1,pic:m.art.poster?.hash||row.pic}
   continue
  }
  const movie=!b.independent&&filmTitle(row.path)
  delete b.path
  if(movie&&lookup(movie,1,'',true))Object.assign(b,{independent:true,searchTitle:movie,season:1,title:movie,ep:'正片',episodeNo:1})
  if(!b.independent)continue
  const k=b.aid||'movie:'+movie
  if(!groups.has(k))groups.set(k,[])
  groups.get(k).push(b);files.set(b,row.path)
  row.banying=b
 }
 // Split absolute numbering only across known completed seasons and a
 // uniquely identifiable sequel. Preserve the release number on each file.
 const batches=[]
 for(const items of groups.values()){
  const b=items[0]
  let season=b.season,hit=lookup(b.searchTitle,season,b.seriesYear,b.ep==='正片')
  // Streaming releases sometimes split an anthology film into S01E01... files.
  // Require the work title plus an independent segment title or known part count.
  if(!hit&&season===1&&b.ep!=='正片'){
   const film=lookup(b.searchTitle,1,b.seriesYear,true)
   const numbers=new Set(items.filter(x=>!x.special).map(x=>x.episodeNo))
   if(film?.type==='movie'&&film.bgm&&[film.en,film.jp,film.cn].some(n=>key(n)===key(b.searchTitle))&&
      numbers.size>=2&&numbers.has(1)&&Math.max(...numbers)===numbers.size&&
      (film.episodes===numbers.size||items.some(x=>{
       const suffix=path.basename(files.get(x)).match(/\bS0?1E\d{1,3}[\s._-]+(.+?)(?:[._ -](?:480p|720p|1080p|2160p|WEB|BluRay)|\.[^.]+$)/i)?.[1]
       return suffix&&key(suffix)!==key(b.searchTitle)&&film.parts?.includes(key(suffix))
      })))hit=film
  }
  if(!hit&&season===1){
   const bilingual=b.searchTitle.match(/^([a-zA-Z][a-zA-Z\s'!?-]+)\s+([\u3040-\u9fff]+)$/)
   if(bilingual){
    const a=lookup(bilingual[1]),c=lookup(bilingual[2])
    if(c&&(!a||a===c))hit=c
   }
  }
  if(!hit&&season===1&&/ II$/i.test(b.searchTitle))hit=lookup(b.searchTitle.slice(0,-3),2,b.seriesYear)
  if(!hit&&b.ep==='正片')hit=lookup(b.searchTitle.replace(/^(?:劇場版|剧场版|Gekijouban)\s*/i,''),1,b.seriesYear,true)
  if(!hit&&season===1&&b.searchTitle.length>8){
   const two=lookup(b.searchTitle,2)
   if(two?.en&&key(two.en)===key(b.searchTitle)+'2')hit=two
  }
  if(hit&&season>1&&items.every(x=>x.special||x.episodeNo===x.fileEpisode)){
   // A tagged sequel can still carry absolute release numbers. Avoid shifting
   // partial seasons unless their numbers exceed the known local range.
   let offset=0
   for(let s=1;s<season;s++){
    const prev=lookup(b.searchTitle,s)
    if(!prev?.episodes||prev===hit){offset=0;break}
    offset+=prev.episodes
    const part=prev.en&&lookup(prev.en+' Part 2')
    if(part?.episodes&&part!==prev&&part!==hit&&part.year<=hit.year)offset+=part.episodes
   }
   const regular=items.filter(x=>!x.special)
   if(offset&&regular.length&&regular.every(x=>x.episodeNo>offset&&x.episodeNo-offset<=(hit.episodes||26))&&
      (hit.episodes?regular.some(x=>x.episodeNo>hit.episodes):regular.some(x=>x.episodeNo===offset+1)&&regular.some(x=>x.episodeNo>offset+1))){
    for(const x of regular){x.episodeNo-=offset;x.ep='第 '+x.episodeNo+' 集'}
   }
  }
  let remaining=items
  while(hit?.episodes>0&&['tv','web','ona'].includes(hit.type)&&season<12){
   const later=remaining.filter(x=>!x.special&&x.episodeNo>hit.episodes)
   if(!later.length)break
   const part=hit.en&&lookup(hit.en+' Part 2')
   const next=part&&part!==hit?part:lookup(b.searchTitle,season+1)||lookup(hit.en||hit.jp,season+1)
   if(!next||next===hit||next.year&&hit.year&&next.year<hit.year)break
   if(!next.episodes&&later.some(x=>x.episodeNo-hit.episodes>30))break
   const keep=remaining.filter(x=>x.special||x.episodeNo<=hit.episodes)
   if(keep.length)batches.push([keep,hit])
   for(const x of later){x.episodeNo-=hit.episodes;x.season=season+1;x.ep='第 '+x.episodeNo+' 集'}
   remaining=later;season++;hit=next
  }
  batches.push([remaining,hit])
 }
 const missing=new Map()
 for(const [items,hit] of batches){
  const b=items[0]
  if(!hit&&/^(jiraiglico|jiraiguriko|地雷グリコ|地雷格力高)$/.test(key(b.searchTitle))&&b.season===1&&(!b.seriesYear||b.seriesYear==='2026')){
   const known=require('./series.cjs').known
   const hash=createHash('sha1').update('series:'+key(b.searchTitle)+':'+(b.seriesYear||'')+':1').digest('hex')
   for(const x of items)Object.assign(x,{title:known.name_cn,original:known.name,aliases:b.searchTitle+' '+known.name,air:20261113,seriesYear:2026,pic:fs.existsSync('work/'+hash+'.jpg')?hash:undefined})
  }
  if(!hit)continue
  const title=hit.cn||hit.jp||hit.en
  const aliases=[...new Set([b.title,b.searchTitle,hit.en,hit.jp,hit.cn].filter(Boolean))].join(' ')
  const aid=hit.id?'al-'+hit.id:hit.bgm?'bgm-'+hit.bgm:b.aid
  let pic=!ambiguous.has(hit.id)&&covers.get(hit.id)||undefined
  if(!pic&&hit.bgm){
   const hash=imageKey(hit.bgm)
   if(fs.existsSync('work/'+hash+'.jpg'))pic=hash
   else missing.set(hit.bgm,items)
  }
  for(const x of items){
   Object.assign(x,{aid,title,original:hit.jp||hit.en,aliases,seriesYear:hit.year||x.seriesYear,
    air:hit.air||0,episodeTotal:hit.episodes||undefined,anilist:hit.id||undefined,bgm:hit.bgm||undefined,pic})
  }
 }
 reconcile(rows)
 for(const {banying:b} of rows)if(b?.bgm&&!b.pic){
  const hash=imageKey(b.bgm)
  if(fs.existsSync('work/'+hash+'.jpg'))b.pic=hash
  else if(!missing.has(b.bgm))missing.set(b.bgm,[b])
 }
 return missing
}
let queue=new Map(),busy=false
const attempts=new Map()
async function posters(missing,notify){
 queue=missing
 if(busy)return
 busy=true
 try{
  while(queue.size){
   const id=queue.keys().next().value
   queue.delete(id)
   if(!Number.isSafeInteger(id)||id<1||attempts.get(id)>Date.now())continue
   const hash=imageKey(id),file='work/'+hash+'.jpg'
   if(fs.existsSync(file))continue
   attempts.set(id,Date.now()+3600000)
   try{
    const get=require('./series.cjs').request
    const result=JSON.parse(await get('https://api.bgm.tv/v0/subjects/'+id))
    const url=result.images?.common
    if(result.id===id&&/^https:\/\/lain\.bgm\.tv\/r\/[\w/.-]+\.jpg$/.test(url)){
     const img=await get(url)
     if(img[0]===255&&img[1]===216){
      await fs.promises.writeFile(file,img)
      notify(id,hash)
     }
    }
   }catch{}
   await new Promise(r=>setTimeout(r,1250))
  }
 }finally{busy=false}
}
module.exports={lookup,build,posters}
