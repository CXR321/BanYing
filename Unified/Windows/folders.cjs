'use strict'
const fs=require('fs'),path=require('path'),crypto=require('crypto')
const MAX_SUB_BYTES=8*1024*1024
const formats=/\.(mp4|mkv|m4v|mov|webm|avi|ts|wmv|flv|m2ts|mts|mpg|mpeg|3gp|ogv)$/i
function key(p){return path.resolve(p).toLowerCase()}
function allowed(root,p){
 if(Array.isArray(root))return root.some(dir=>allowed(dir,p))
 try{
 const rel=path.relative(fs.realpathSync(root),fs.realpathSync(p))
 return !!rel&&!rel.startsWith('..'+path.sep)&&rel!=='..'&&!path.isAbsolute(rel)
 }catch{return false}
}
function fileId(p){
 const h=crypto.createHash('sha256').update('BanYing/folder/v1/'+key(p)).digest('hex')
 return [h.slice(0,8),h.slice(8,12),'5'+h.slice(13,16),'a'+h.slice(17,20),h.slice(20,32)].join('-')
}
// Count unique regular episodes before headset resume positions are merged.
// The desktop summary can lag behind both episode history and recentplays.
function desktopCounts(rows){
 const seen=new Map(),available=new Map()
 for(const x of rows){
  if(x.plain||!x.aid||!(x.eid>0)||x.special)continue
  if(!seen.has(x.aid)){seen.set(x.aid,new Set());available.set(x.aid,new Set())}
  available.get(x.aid).add(x.eid)
  x.desktopSeen=!!x.seenAt||Number(x.pos)>=.90
  if(x.desktopSeen)seen.get(x.aid).add(x.eid)
 }
 for(const x of rows){
  const episodes=seen.get(x.aid)
  if(!episodes)continue
  x.desktopSeen=!x.special&&episodes.has(x.eid)
  const total=Math.max(x.episodeTotal||0,available.get(x.aid).size,Number(x.watched)||0)
  x.episodeTotal=total
  x.watched=Math.min(total,Math.max(Number(x.watched)||0,episodes.size))
 }
 return rows
}

async function collect(roots,library){
 const all=[],seen=new Set(),labels=new Set()
 if(!Array.isArray(roots))roots=[roots]
 for(const root of roots){
 const base=path.basename(root)||path.parse(root).root[0]
 let label=base,n=2
 while(labels.has(label.toLowerCase()))label=base+' ('+(n++)+')'
 labels.add(label.toLowerCase())
 for(const x of await collectOne(root,library)){
 if(seen.has(key(x.path))||!allowed(root,x.path))continue
 seen.add(key(x.path))
 if(roots.length>1)x.folder=[label,x.folder].filter(Boolean).join('/')
 all.push(x)
 }
 }
 return desktopCounts(all)
}
// Match the work, not encoding tags. Keep the year and any episode/cut
// identifiers before the resolution so remakes and TV episodes stay separate.
function movieStem(stem){
 const m=stem.normalize('NFKC').match(/^(.+?)[ ._-]+[([]?((?:19|20)\d{2})[)\]]?(?=$|[ ._-]+(?:480|576|720|1080|1440|2160|4320)[pi]\b)/i)
 if(!m||/\bS\d{1,2}E\d+|第\d+[话集]/i.test(m[1]))return
 const title=m[1].replace(/[._]+/g,' ').trim()
 return {title,year:+m[2],key:title.toLowerCase().replace(/[\s-]+/g,'')+':'+m[2]}
}
function field(xml,name){
 // Read scalar values only. Never resolve XML entities, URLs or file paths.
 const raw=xml.match(new RegExp('<'+name+'\\s*>([\\s\\S]{1,1024}?)</'+name+'>','i'))?.[1]||''
 return raw.trim().replace(/^<!\[CDATA\[([\s\S]*)\]\]>$/,'$1').replace(/<[^>]*>/g,'')
  .replace(/&(amp|quot|apos|lt|gt);/g,(_,k)=>({amp:'&',quot:'"',apos:"'",lt:'<',gt:'>'})[k])
  .replace(/\s+/g,' ').trim().slice(0,180)
}
async function movieInfo(root,file,files,single){
 const {dir,name}=path.parse(file),base=name.toLowerCase(),parsed=movieStem(name)
 const find=(kind,ext)=>files.get(base+(kind?'-'+kind:'')+'.'+ext)||(single&&files.get((kind||'movie')+'.'+ext))
 const nfo=find('','nfo')
 if(!nfo&&(!parsed||!/(?:480|576|720|1080|1440|2160|4320)[pi]\b/i.test(name)))return
 let xml=''
 if(nfo){
  const f=path.join(dir,nfo)
  if(allowed(root,f)&&(await fs.promises.stat(f)).size<=1024*1024){
   const text=await fs.promises.readFile(f,'utf8')
   if(/<movie(?:\s|>)/i.test(text)&&!/<!(?:DOCTYPE|ENTITY)/i.test(text))xml=text
   else if(/<episodedetails\b/i.test(text))return
  }
 }
 const title=field(xml,'title')||parsed?.title||field(xml,'originaltitle')
 if(!title)return
 const year=Number(field(xml,'year'))||parsed?.year||0
 const original=field(xml,'originaltitle')||parsed?.title||title
 const art={}
 for(const kind of ['poster','backdrop','fanart','logo']){
  if(kind==='fanart'&&art.backdrop)continue
  const entry=find(kind,'jpg')||find(kind,'png')||find(kind,'jpeg')
  if(!entry)continue
  const f=path.join(dir,entry)
  if(!allowed(root,f))continue
  const st=await fs.promises.stat(f)
  if(!st.size||st.size>8*1024*1024)continue
  const hash=crypto.createHash('sha1').update(JSON.stringify([key(f),st.size,st.mtimeMs])).digest('hex')
  art[kind==='fanart'?'backdrop':kind]={hash,entry}
 }
 const aid='movie-'+crypto.createHash('sha1').update(key(dir)+'|'+original.toLowerCase()+'|'+year).digest('hex')
 return {aid,title,original,year,art}
}
function movieImage(roots,rows,hash){
 for(const row of rows){
  if(!row.localMovie)continue
  const item=Object.values(row.localMovie.art).find(a=>a.hash===hash)
  if(!item)continue
  const f=path.join(path.dirname(row.path),item.entry)
  if(!allowed(roots,f)||!fs.lstatSync(f).isFile()||fs.statSync(f).size>8*1024*1024)return
  const bytes=fs.readFileSync(f)
  if(bytes.subarray(0,3).toString('hex')==='ffd8ff'||bytes.subarray(0,8).toString('hex')==='89504e470d0a1a0a')return bytes
 }
}
async function collectOne(root,library){
 if(!root||!path.isAbsolute(root))throw Error('Please select a folder')
 const found=new Map(library.map(x=>[key(x.path),x])),all=[],stack=[root]
 const seen=new Set()
 while(stack.length){
 const folder=stack.pop()
 let items
 try{items=await fs.promises.readdir(folder,{withFileTypes:true})}catch{continue}
 const files=new Map(items.filter(e=>e.isFile()&&!e.name.startsWith('.')).map(e=>[e.name.toLowerCase(),e.name]))
 const single=[...files.keys()].filter(n=>formats.test(n)).length===1
 for(const item of items){
 if(item.name.startsWith('.')||item.isSymbolicLink()||['$RECYCLE.BIN','System Volume Information'].includes(item.name))continue
 const p=path.join(folder,item.name)
 if(item.isDirectory()){stack.push(p);continue}
 if(!item.isFile()||!formats.test(p)||seen.has(key(p)))continue
 const st=await fs.promises.stat(p).catch(()=>null)
 if(!st?.size)continue
 const id=fileId(p),name=path.parse(p).name
 const x=found.get(key(p))||{id,path:p,aid:id,eid:0,name,title:name,ep:'电脑视频',pic:'',duration:0,pos:0,last:0,played:0,added:st.mtimeMs/1000+62135596800,plain:true,rel:[]}
 const localMovie=await movieInfo(root,p,files,single).catch(()=>null)
 const extra=localMovie?{localMovie,backdrop:localMovie.art.backdrop?.hash,logo:localMovie.art.logo?.hash,pic:localMovie.art.poster?.hash||x.pic}:{}
 if(localMovie&&x.plain)Object.assign(extra,{aid:localMovie.aid,title:localMovie.title,original:localMovie.original,ep:'正片',episodeNo:1,episodeTotal:1,independent:true})
 all.push({...x,...extra,stamp:Math.trunc(st.mtimeMs),downloaded:st.birthtimeMs||st.mtimeMs,size:st.size,folder:path.relative(root,folder).split(path.sep).join('/'),filename:item.name})
 seen.add(key(p))
 }
 }
 return all
}
module.exports={allowed,collect,desktopCounts,movieImage}

// Only enumerate regular text subtitle files adjacent to an indexed movie.
const subExt=/\.(ass|ssa|srt|vtt)$/i
function episode(stem){
 const s=stem.normalize('NFKC').toLowerCase().replace(/[【\[][^】\]]*[】\]]/g,t=>/^[【\[]\d{1,3}[】\]]$/.test(t)?' '+t.slice(1,-1)+' ': ' ')
 const m=s.match(/^(.*?)(?:(?:s(\d{1,2})[ ._-]*)?(ep?|sp|ova|oad|op|ed|第)[ ._-]*|[\s._-]+)(\d{1,3})(?!\d)(?:[话集話]|(?=$|[\s._\-「(]))/i)
 if(!m)return ''
 let title=m[1].replace(/(?:^|[ ._-])(?:19|20)\d\d\s*$/,'').replace(/[^\p{L}\p{N}]/gu,'')
 if(!title||/creditless|promotionclip|trailer|bonus|特典/.test(title))return ''
 return [title,Number(m[2]||0),/^(e|ep|第)?$/.test(m[3]||'')?'ep':m[3],+m[4]].join('|')
}
function episodeRank(a,b){
 const left=episode(a),right=episode(b)
 if(!left||!right)return 0
 if(left===right)return 50
 // A single romanization typo is safe only with a long, otherwise identical
 // series name and the same season, episode kind and number.
 const [x,...u]=left.split('|'),[y,...v]=right.split('|')
 if(u.join('|')!==v.join('|')||x.length<10||x.length!==y.length)return 0
 let differences=0
 for(let i=0;i<x.length;i++)if(x[i]!==y[i]){
  if(!/^[a-z]{2}$/.test(x[i]+y[i])||++differences>1)return 0
 }
 return 40
}
function languageRank(label){
 const zh=/(?:^|[^a-z])(?:sc|tc|chs|cht|chi|zho|zh|chinese|gb|big5)(?![a-z])|简体|简中|繁体|繁中|中文|中字|中日|日中|簡體|繁體|chs[j&]|cht[j&]/i.test(label),ja=/(?:^|[^a-z])(?:ja|jp|jpn|jap|japanese)(?![a-z])|中日|日中|日语|日文|日語|日本語|ch[st]jp/i.test(label)
 if(zh)return (ja?6:4)+Number(/(?:^|[^a-z])sc(?![a-z])|chs|hans|zh[-_.]?cn|简体|简中|簡體/i.test(label))
 return ja||/(?:^|[^a-z])(?:en|eng|english)(?![a-z])|英文|英语/i.test(label)?0:1
}
function sampleRank(bytes){
 const data=bytes.subarray(0,65536)
 let text=data.toString('utf8')
 if(data[0]===255&&data[1]===254)text=data.toString('utf16le')
 else if(text.includes('\uFFFD'))text=new TextDecoder('gb18030').decode(data)
 let chinese=0,kana=0
 for(const line of text.split('\n')){
  const body=/^Dialogue:/i.test(line)?line.split(',').slice(9).join(','):/[:\[]/.test(line)?'':line
  for(const part of body.split('\\N')){
   if(/[ぁ-ヿ]/.test(part))kana++
   else if(/[一-鿿].*[一-鿿]/.test(part))chinese++
  }
 }
 return chinese>=6&&chinese*4>=kana?(kana>=6?6:4):1
}
module.exports.languageRank=languageRank
function subScore(movie,name){
 const a=movie.normalize('NFKC').toLowerCase(),b=name.replace(subExt,'').normalize('NFKC').toLowerCase()
 const ma=movieStem(a),mb=movieStem(b)
 if(ma&&mb&&ma.key!==mb.key)return 0
 const rank=a===b?100:b.startsWith(a+'.')?80:ma&&mb?65:episodeRank(a,b)
 if(!rank)return 0
 const label=b.startsWith(a)?b.slice(a.length):b
 return (rank>=80?1000:0)+100*languageRank(label)+rank+Number(/(?:^|[._ -])default(?:[._ -]|$)/.test(label))
}
function tracks(roots,x){
 if(!x||!allowed(roots,x.path))return []
 const dir=path.dirname(x.path),movie=path.parse(x.path).name
 const out=[]
 for(const ent of fs.readdirSync(dir,{withFileTypes:true})){
  if(!ent.isFile()||!subExt.test(ent.name)||ent.name.startsWith('.'))continue
  const file=path.join(dir,ent.name)
  if(!allowed(roots,file))continue
  const size=fs.statSync(file).size
  if(!size||size>MAX_SUB_BYTES)continue
  out.push({name:ent.name,file,id:fileId(file),score:subScore(movie,ent.name)})
 }
 // A movie with one adjacent track often has a translated subtitle name.
 if(out.length===1&&!out[0].score&&!movieStem(out[0].name.replace(subExt,''))&&
    !(episode(movie)&&episode(out[0].name.replace(subExt,'')))&&fs.readdirSync(dir,{withFileTypes:true}).filter(e=>e.isFile()&&formats.test(e.name)).length===1)out[0].score=1
 // Keep every authorized sidecar selectable even when automatic matching fails.
 return out.sort((a,b)=>b.score-a.score||a.name.localeCompare(b.name,'zh',{numeric:true}))
}
function subtitles(roots,x,pick){
 const all=tracks(roots,x)
 const auto=all[0]?.score?all[0]:null
 const chosen=pick==='auto'?auto:all.find(t=>t.id===pick)
 const result={files:all.map(({name,id})=>({name,id})),auto:auto?.id||''}
 if(chosen){
  const bytes=fs.readFileSync(chosen.file)
  if(bytes.length>MAX_SUB_BYTES)throw Error('Subtitle too large')
  result.content=bytes.toString('base64');result.name=chosen.name
 }
 return result
}
module.exports.tracks=tracks
module.exports.subtitles=subtitles
module.exports.subScore=subScore
const runTool=require('node:util').promisify(require('node:child_process').execFile)
const pendingSubs=new Map()
async function cachedSub(key,load){
 if(pendingSubs.has(key))return pendingSubs.get(key)
 if(pendingSubs.size>=10)pendingSubs.delete(pendingSubs.keys().next().value)
 const task=load()
 pendingSubs.set(key,task)
 try{return await task}catch(e){pendingSubs.delete(key);throw e}
}
async function withEmbedded(roots,x,pick,player){
 const result=subtitles(roots,x,pick)
 if(!player||!allowed(roots,x.path)||!/[.]mkv$/i.test(x.path))return result
 const tool=(name,args)=>runTool(path.join(player,'ffmpeg',name+'.exe'),['-v','error','-protocol_whitelist','file','-f','matroska','-i',x.path,...args],{windowsHide:true,timeout:18000,maxBuffer:MAX_SUB_BYTES,encoding:'buffer'})
 try{
  const stat=fs.statSync(x.path),key=JSON.stringify([x.path,stat.size,stat.mtimeMs])
  const tracks=await cachedSub(key,async()=>{
   const {stdout}=await tool('ffprobe',['-select_streams','s','-show_entries','stream=index,codec_name:stream_tags=title,language:stream_disposition=default','-of','json'])
   return JSON.parse(stdout).streams.flatMap(s=>{
    const ext=({subrip:'srt',ass:'ass',ssa:'ass',webvtt:'vtt',mov_text:'srt'})[s.codec_name]
    if(!ext||!Number.isInteger(s.index))return []
    const lang=(s.tags?.title||s.tags?.language||'字幕').slice(0,72)
    return [{name:'内挂 · '+lang+' #'+s.index+'.'+ext,id:fileId(x.path+'#embedded:'+s.index),ext,index:s.index,priority:2*languageRank(lang+" "+(s.tags?.language||""))+(s.disposition?.default||0)}]
   }).sort((a,b)=>b.priority-a.priority)
  })
  const side=result.files.find(t=>t.id===result.auto)
  const stem=path.parse(x.path).name
  const sideLabel=side?path.parse(side.name).name:''
  let sideRank=languageRank(sideLabel.toLowerCase().startsWith(stem.toLowerCase())?sideLabel.slice(stem.length):sideLabel)
  if(sideRank===1&&side&&result.name===side.name&&result.content)sideRank=sampleRank(Buffer.from(result.content.slice(0,87384),'base64'))
  const preferInner=tracks.length&&(!side||Math.floor(tracks[0].priority/2)>sideRank)
  if(preferInner)result.auto=tracks[0].id
  result.files.splice(side&&!preferInner?1:0,0,...tracks.map(({id,name})=>({id,name})))
  const t=pick==='auto'?(preferInner?tracks[0]:null):tracks.find(t=>t.id===pick)
  if(!t)return result
  const content=await cachedSub(key+':'+t.index,async()=>{
   const {stdout}=await tool('ffmpeg',['-map','0:'+t.index,'-f',t.ext==='vtt'?'webvtt':t.ext,'pipe:1'])
   if(!stdout.length)throw Error('Empty subtitle')
   return stdout.toString('base64')
  })
  Object.assign(result,{name:t.name,content})
 }catch(e){if(pick==='auto'&&result.content)result.auto=result.files.find(t=>t.name===result.name)?.id||'';else if(e.code!=='ENOENT')result.error='内挂字幕读取失败，请重试或选择外挂字幕'}
 return result
}
module.exports.withEmbedded=withEmbedded
