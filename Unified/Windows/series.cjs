'use strict'
const fs=require('node:fs'),path=require('node:path'),crypto=require('node:crypto')
const digest=s=>crypto.createHash('sha1').update(s).digest('hex')
const norm=s=>s.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}]/gu,'')
const known={name:'地雷グリコ',name_cn:'地雷格力高',date:'2026-11-13',images:{common:'https://lain.bgm.tv/r/400/pic/cover/l/1c/34/697261_Pl7H2.jpg'}}
function parse(name,folder=""){
 name=name.normalize('NFKC').replace(/【/g,'[').replace(/】/g,']')
 if(/(?:^|[\s._\[-])(?:Menu|NCOP|NCED|Creditless|OP|ED|PV|CM|Trailer|Preview|SP|OVA|OAD|Specials?)\s*\d*(?=$|[\s._\]-])/i.test(name)||/^(SPs?|Extras?|特典|菜单|NCOP|NCED)$/i.test(folder))return
 // Adjacent fansub tags [group][title][04][1080p] and [group] title [04].
 name=name.replace(/^\[[^\]]+\]\s*\[([^\]]+)\]\s*(?=\[\d{1,3}(?:v\d)?\])/i,'$1 ')
  .replace(/\[(\d{1,3})(?:v\d)?\]/gi,' - $1 ')
  .replace(/^\s*-\s*(?=\d)/,'')
  .replace(/(\d)v\d(?=\s|$)/gi,'$1')
 if(/(?:^|[\s-])\d{1,3}\.\d(?=\s|$)/.test(name))return
 const clean=name.normalize('NFKC').replace(/\[[^\]]*\]/g,v=>/^\[\d{1,3}\]$/.test(v)?' '+v.slice(1,-1)+' ': ' ').replace(/[._]+/g,' ').trim()
 const m=clean.match(/^(.+?)[\s-]+(?:\(?((?:19|20)\d{2})\)?[\s-]+)?(?:S(\d{1,2})\s*)?(?:EP?|第|-\s*)(\d{1,3})(?:話|话|集)?(?=\s|-|$)/i)
 if(!m){
  const loose=clean.match(/^(.+?)\s+(\d{2,3})(?:\s+(?:WEB|BD|1080p|720p|2160p)\b.*)?$/i)
  if(loose&&!/^(?:ep|season|s|vol|disc|part|第)$/i.test(loose[1]))return {title:loose[1],year:'',season:1,number:+loose[2],loose:true}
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
  if(x.localMovie||x.imported||x.eid>0||!x.plain&&!String(x.aid).startsWith('folder-'))continue
  const q=parse(path.parse(x.path).name,path.basename(path.dirname(x.path)))
  if(!q||!norm(q.title)||!q.number||!q.season)continue
  const key=[norm(q.title),q.year,q.season].join(':')
  const id=digest((q.bare?path.dirname(x.path).toLowerCase()+'|':'')+key)
  if(!groups.has(id))groups.set(id,{q,key,items:[]})
  groups.get(id).items.push(x)
  x.episodeNo=q.number
 }
 for(const [id,{q,key,items}] of groups){
  if((q.bare||q.loose)&&new Set(items.map(x=>x.episodeNo)).size<2){for(const x of items)delete x.episodeNo;continue}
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
   x.independent=true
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
module.exports={parse,match,decorate,request,known}


// Independent recognition deliberately uses filenames only. No provider ID,
// progress, subtitle path or downloaded-file identifier is used as a hint.
const extraTag=/(?:舞台挨拶|予告|劇中ゲームPV|映像特典)|(?:^|[\s._\[\(-])(?:Menu|NC(?:OP|ED)|Creditless|OP|ED|PV|CM|Trailer|Preview|Promotion Clip|Teaser|Making|Interview|Tokuten|Audio Commentary|MV|特典映像|予告|映像特典)(?:\s*\d+(?:v\d|[a-z])?)?(?=$|[\s._\]\)-])|(?:話|话|集)preview/i
const specialDir=/^(?:SPs?|OVA|OAD|Specials?|特別篇|特别篇|特典)$/i
const extraDir=/^(?:Extras?|Menus?|NC(?:OP|ED)|PV|CM|CDs?|Scans?|特典映像|菜单|メニュー)$/i
const stripBoundary=s=>s.replace(/^[\s._-]+|[\s._-]+$/g,'').replace(/\s+/g,' ')
function seasonInfo(title,season){
 const tag=title.match(/(?:[\s.-]+(?:S|Season\s*)(\d{1,2})|[\s.-]*(?:第([零一二三四五六七八九十\d]{1,2})[季期])|[\s.-]+(\d{1,2})(?:st|nd|rd|th)\s+Season)$/i)
 if(!tag)return {title,season}
 const num=tag[1]||tag[2]||tag[3],value=Number(num)||'零一二三四五六七八九十'.indexOf(num)
 const base=stripBoundary(title.slice(0,tag.index))
 return value>0&&base&&(season===1||season===value)?{title:base,season:value}:{title,season}
}
function localCandidate(x){
 if(typeof x.path!=='string')return
 const p=path.parse(x.path.replace(/\\/g,'/'))
 const folder=path.basename(p.dir),parent=path.basename(path.dirname(p.dir))
 let stem=p.name.normalize('NFKC').replace(/【/g,'[').replace(/】/g,']')
 if(extraTag.test(stem)||/\[IV\d*\]/i.test(stem)||extraDir.test(folder))return
 // Some fansub groups keep the actual title in full-width brackets. Also
 // support Japanese episode tags without spaces and release-final markers.
 stem=stem.replace(/^\[[^\]]+\]\s*\[([^\]]+)\]\s*(?=-\s*\d)/,'$1 ')
  .replace(/(\S)第(\d{1,3})[話话集].*$/,'$1 EP$2')
  .replace(/\s+第(\d{1,3})[話话集][「『].*$/,' EP$1')
  .replace(/\s+#(\d{1,3})(?=\s|$)/,' EP$1')
  .replace(/(\d)\s+END(?=\s|$)/i,'$1')
  .replace(/\(TV\s+S(\d+)\s+(\d{4})\)\.\s+(\d+);.*$/i,'$2 S$1E$3')
 const specialFolder=specialDir.test(folder)
 const folderTag=folder.match(/^(?:Season\s*|S)(\d{1,2})$/i)
 const container=(specialFolder||folderTag?parent:folder).replace(/\[[^\]]*\]/g,' ').trim()
 const amb=stem.match(/\[(\d{1,3})[_／/](\d{1,3})\]/)
 if(amb)stem=stem.replace(amb[0],'['+amb[1]+']')
 let special=''
 const mini=stem.match(/\[Minidora(?:\s*(Ex)?(\d+))?\]/i)
 if(mini){
  special=mini[1]?'迷你剧 EX':'迷你剧'
  stem=stem.replace(mini[0],' EP'+(mini[2]||1)+' ')
 }
 // Flatten the title in contiguous [group][title][episode] releases before
 // dropping codec, resolution and language tags.
 stem=stem.replace(/^\[[^\]]+\]\s*\[([^\]]+)\]\s*(?=\[(?:\d{1,3}(?:\.\d+)?(?:v\d)?|SP\d*|OVA\d*|OAD\d*|Special\d*)\])/i,'$1 ')
   .replace(/\[(SP|OVA|OAD|Special|特別篇|特别篇)\s*(\d{0,3})\]/gi,' $1$2 ')
   .replace(/\[(\d{1,3}\.\d)\]/g,' - $1 ')
   .replace(/\s*\((?:BD|BluRay|DVD|WebRip|WEB-DL)[^)]*\).*$/i,'')
   .replace(/;\s*(?:BD|DVD|WEB).*$/i,'')
   .replace(/\s*(?:TV\s*)?\(((?:19|20)\d\d)\)\s+(\d{1,3})$/i,' $1 EP$2')
 stem=stem.replace(/\[(OVA|SP|OAD)[_-]v\d+\]/ig,' $1 ').replace(/\[Mini Anime\]/ig,' SP ')
 const tagged=stem.match(/(?:^|[\s._-])(SP|OVA|OAD|Special|特別篇|特别篇)\s*(\d{0,3})(?=$|[\s\[\]._-])/i)
 if(tagged){
  special=/^OVA|^OAD/i.test(tagged[1])?tagged[1].toUpperCase():'SP'
  stem=stem.replace(tagged[0],tagged[2]?' EP'+tagged[2]+' ':' ')
  if(!tagged[2]&&!/(?:S\d{1,2}E\d|[- ]\s*\d{1,3}\b|\[\d{1,3}\])/i.test(stem.replace(/\[[^\]]*(?:1080|720|Ma10)[^\]]*\]/gi,'')))stem=stem.trim()+' EP01'
 }
 const half=stem.match(/(?:^|[\s-])(\d{1,3})\.(\d)(?=\s|$)/)
 if(half){special=special||'SP';stem=stem.replace(half[0],' EP'+half[1]+' ')}
 let q=parse(stem,container)
 if(!q&&/^(?:\d{1,3}|S\d{1,2}E\d{1,3})(?:\s|$)/i.test(stem))return
 if(!q){
  // Standalone films need a release marker. A random personal file must
  // never become a metadata search term merely because it ends in .mkv.
  const movie=/(?:劇場版|剧场版|Gekijouban|\bMovie\b|\b(?:the|der) Film\b)/i.test(stem)
  const release=/^\[[^\]]+\]/.test(stem)&&/(?:\[[^\]]*(?:BDRip|WebRip|1080p|2160p|Ma10p|HEVC)|\(BD\s)/i.test(p.name)
  if(special||specialFolder||!(movie||release)||/\[(?:OVA|SP|OAD)\W/i.test(stem))return
  const title=stripBoundary(stem.replace(/^\[[^\]]+\]\s*\[([^\]]+)\]/,'$1 ').replace(/\[[^\]]*\]/g,' ').replace(/\([0-9a-f]{8}\)$/i,''))
  if(!movie&&(/\d{1,3}\s*$/.test(title)||/\[(?:Disc|D)\d+\]/i.test(stem)))return
  if(!norm(title))return
  q={title,season:1,number:1,movie:true}
 }
 if(!Number.isInteger(q.number)||!norm(q.title))return
 if(!q.number||!q.season||specialFolder||folderTag&&+folderTag[1]===0||/(?:^|[ ._-])S00?E\d/i.test(stem))special=special||'SP'
 const identity=seasonInfo(q.title,q.bare&&folderTag?+folderTag[1]:q.season||1)
 if(q.bare&&/^(?:rss下载|下载|动漫|desktop|downloads?|videos?|movies|season|新建文件夹)$/i.test(identity.title))return
 return {...q,...identity,x,special,fileEpisode:amb?+amb[2]:half?Number(half[1]+'.'+half[2]):q.number,
  dual:!!amb,explicit:identity.season>1||/(?:\bS0?1E\d|第[一1]季|Season\s*0?1\b)/i.test(stem)}
}
function recognize(rows){
 const candidates=rows.map(localCandidate).filter(Boolean)
 const anchors=new Map()
 // [01_49] in S3 is evidence of both numbering schemes. Require repeated
 // agreement and never extrapolate past the range actually observed.
 for(const q of candidates){
  if(!q.dual||!q.explicit||q.special||q.fileEpisode<=q.number)continue
  const key=norm(q.title),offset=q.fileEpisode-q.number
  if(!anchors.has(key))anchors.set(key,new Map())
  const sets=anchors.get(key),id=q.season+':'+offset
  if(!sets.has(id))sets.set(id,{season:q.season,offset,nums:new Set(),year:q.year})
  sets.get(id).nums.add(q.fileEpisode)
 }
 const groups=new Map()
 for(const q of candidates){
  if(!q.special&&!q.dual){
   const options=[...(anchors.get(norm(q.title))?.values()||[])].filter(a=>a.nums.size>=2&&(!q.explicit||q.season===a.season)&&q.number>=Math.min(...a.nums)&&q.number<=Math.max(...a.nums)&&(!a.year||!q.year||a.year===q.year))
   if(options.length===1){q.season=options[0].season;q.number-=options[0].offset}
  }
  // Punctuation can itself mark a sequel: e.g. Gochuumon ... ? vs ??.
  const suffix=q.title.normalize('NFKC').match(/(?:[?!]{2,}|♭)$/)?.[0]||''
  const key=[norm(q.title)+suffix,q.year||'',q.season,q.movie?'film':'series'].join(':')
  if(!groups.has(key))groups.set(key,[])
  groups.get(key).push(q)
 }
 for(const [key,items] of groups){
  const first=items[0],numbers=[...new Set(items.filter(q=>!q.special).map(q=>q.number))].sort((a,b)=>a-b)
  if(numbers.length<2&&items.every(q=>(q.loose&&!/^\[[^\]]+\].*(?:BDRip|WebRip|1080p|2160p|HEVC)/i.test(path.basename(q.x.path))||q.bare&&!q.explicit)&&!q.special&&!q.movie))continue
  // Only infer a season-relative offset on a contiguous cour with a
  // plausible season boundary. Keep the original number for corrections.
  const count=numbers.length,start=numbers[0],last=numbers[count-1]
  const offset=first.season>1&&[11,12,13,22,23,24,25,26].includes(count)&&
   start>=12&&last-start+1===count&&items.every(q=>q.number===q.fileEpisode)&&
   (start-1)>=11*(first.season-1)&&(start-1)<=27*(first.season-1)&&(last>26||start===13&&last===25)?start-1:0
  const aid='by-'+digest(key),label=first.title+(first.season>1?' · S'+first.season:'')
  for(const q of items){
   const x=q.x
   x.independent=true
   x.aid=aid
   x.original=q.title
   x.title=label
   x.season=q.season
   x.seriesYear=q.year||''
   x.searchTitle=first.title
   x.aliases=first.title+' '+q.title
   x.fileEpisode=q.fileEpisode
   x.special=!!q.special
   if(q.special){
    delete x.episodeNo
    x.specialKey=q.special+':'+q.fileEpisode
    x.ep=q.special+' '+q.fileEpisode
   }else{
    delete x.specialKey
    x.episodeNo=q.number-offset
    x.ep=q.movie?'正片':'第 '+x.episodeNo+' 集'
   }
  }
 }
 return rows
}
Object.assign(module.exports,{recognize,extraTag,extraDir,specialDir})
