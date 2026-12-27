'use strict'
const fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto')
const digest=s=>crypto.createHash('sha1').update(s).digest('hex')
const norm=s=>s.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}]/gu,'')
const known={name:'地雷グリコ',name_cn:'地雷格力高',date:'2026-11-13',images:{common:'https://lain.bgm.tv/r/400/pic/cover/l/1c/34/697261_Pl7H2.jpg'}}
function parse(name,folder=""){
 const clean=name.normalize('NFKC').replace(/\[[^\]]*\]/g,v=>/^\[\d{1,3}\]$/.test(v)?' '+v.slice(1,-1)+' ': ' ').replace(/[._]+/g,' ').trim()
 const m=clean.match(/^(.+?)[\s-]+(?:\(?((?:19|20)\d{2})\)?[\s-]+)?(?:S(\d{1,2})\s*)?(?:EP?|第|-\s*)(\d{1,3})(?:話|话|集)?(?=\s|-|$)/i)
 if(!m){
  const n=clean.match(/^(?:S(\d{1,2})\s*)?(?:EP?|第)?(\d{1,3})(?:集|话|話)?(?:\s|$)/i)
  const title=folder.replace(/\[[^\]]*\]/g,' ').replace(/[._]/g,' ').trim()
  if(!n||!title)return
  const year=title.match(/(?:^|\s)((?:19|20)\d\d)$/)
  return {title:year?title.slice(0,year.index).trim():title,year:year?.[1]||'',season:+n[1]||1,number:+n[2],bare:true}
 }
 if(!norm(m[1]))return
 return {title:m[1].trim(),year:m[2]||'',season:+m[3]||1,number:+m[4]}
}
function match(q,list){
 const hits=list.filter(x=>x.name&&x.name_cn&&(!q.year||x.date?.startsWith(q.year+'-'))&&
  [x.name,x.name_cn,...(x.alias||[])].some(v=>typeof v==='string'&&norm(v)===norm(q.title)))
 return hits.length===1?hits[0]:null
}
const jobs=new Map()
let tail=Promise.resolve()
function enqueue(key,task){
 if(jobs.has(key))return
 jobs.set(key,Date.now())
 tail=tail.then(task).catch(()=>{}).finally(()=>{setTimeout(()=>jobs.delete(key),3600000).unref()})
}
async function request(url,opts={}){
 const r=await fetch(url,{...opts,signal:AbortSignal.timeout(6500),redirect:'error',headers:{'User-Agent':'CXR321/BanYing (https://github.com/CXR321/BanYing)','Content-Type':'application/json'}})
 if(!r.ok)throw Error('metadata')
 const chunks=[]
 let size=0
 for await(const b of r.body){if((size+=b.length)>1500000)throw Error('size');chunks.push(b)}
 return Buffer.concat(chunks)
}
function decorate(rows,online=false,notify=()=>{}){
 const groups=new Map()
 for(const x of rows){
  if(x.eid>0||!x.plain&&!String(x.aid).startsWith('folder-'))continue
  const q=parse(path.parse(x.path).name,path.basename(path.dirname(x.path)))
  if(!q||!q.title)continue
  const key=[norm(q.title),q.year,q.season].join(':')
  const id=digest(path.dirname(x.path).toLowerCase()+'|'+key)
  if(!groups.has(id))groups.set(id,{q,key,items:[]})
  groups.get(id).items.push(x)
  x.episodeNo=q.number
 }
 for(const [id,{q,key,items}] of groups){
  if(q.bare&&items.length<2){delete items[0].episodeNo;continue}
  const hash=digest('series:'+key),file='work/'+hash+'.series.json',pic='work/'+hash+'.jpg'
  let meta
  if(/^(jiraiglico|jiraiguriko|地雷グリコ|地雷格力高)$/.test(norm(q.title))&&(!q.year||q.year==='2026')&&q.season===1)meta=known
  if(!meta&&online&&fs.existsSync(file))try{meta=JSON.parse(fs.readFileSync(file,'utf8'))}catch{}
  if(!meta&&online&&q.season===1&&q.title.length<=80&&items.length>1&&norm(q.title).length>=2&&!fs.existsSync(file)){
   enqueue(file,async()=>{
    const body=JSON.stringify({keyword:q.title,filter:{type:[6,2]}})
    const found=match(q,JSON.parse(await request('https://api.bgm.tv/v0/search/subjects',{method:'POST',body})).data)
    if(found){const {name,name_cn,date,images}=found;fs.writeFileSync(file,JSON.stringify({name,name_cn,date,images}));notify()}
    await new Promise(r=>setTimeout(r,600))
   })
  }
  const image=meta?.images?.common
  if(image&&/^https:\/\/lain\.bgm\.tv\/[a-zA-Z0-9_./-]+\.jpg$/.test(image)&&!fs.existsSync(pic))enqueue(pic,async()=>{
   const bytes=await request(image)
   if(bytes[0]===255&&bytes[1]===216){fs.writeFileSync(pic,bytes);notify()}
  })
  const hasPic=!!meta&&fs.existsSync(pic)
  for(const x of items){
   x.ep='第 '+x.episodeNo+' 集'
   x.aid='folder-'+id
   x.title=(meta?.name_cn||q.title)+(q.season>1?' · S'+q.season:'')
   x.original=meta?.name||q.title
   x.aliases=q.title+' '+x.original
   x.seriesYear=q.year||meta?.date?.slice(0,4)
   if(hasPic)x.pic=hash
  }
 }
 return rows
}
module.exports={parse,match,decorate}

