'use strict'
const fs=require('fs'),path=require('path'),crypto=require('crypto')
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
 return all
}
async function collectOne(root,library){
 if(!root||!path.isAbsolute(root))throw Error('Please select a folder')
 const found=new Map(library.map(x=>[key(x.path),x])),all=[],stack=[root]
 const seen=new Set()
 while(stack.length){
 const folder=stack.pop()
 let items
 try{items=await fs.promises.readdir(folder,{withFileTypes:true})}catch{continue}
 for(const item of items){
 if(item.name.startsWith('.')||item.isSymbolicLink()||['$RECYCLE.BIN','System Volume Information'].includes(item.name))continue
 const p=path.join(folder,item.name)
 if(item.isDirectory()){stack.push(p);continue}
 if(!item.isFile()||!formats.test(p)||seen.has(key(p)))continue
 const st=await fs.promises.stat(p).catch(()=>null)
 if(!st?.size)continue
 const id=fileId(p),name=path.parse(p).name
 const x=found.get(key(p))||{id,path:p,aid:id,eid:0,name,title:name,ep:'电脑视频',pic:'',duration:0,pos:0,last:0,played:0,added:st.mtimeMs/1000+62135596800,plain:true,rel:[]}
 all.push({...x,size:st.size,folder:path.relative(root,folder).split(path.sep).join('/'),filename:item.name})
 seen.add(key(p))
 }
 }
 return all
}
module.exports={allowed,collect}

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
function subScore(movie,name){
 const a=movie.normalize('NFKC').toLowerCase(),b=name.replace(subExt,'').normalize('NFKC').toLowerCase()
 const rank=a===b?100:b.startsWith(a+'.')?80:episode(a)&&episode(a)===episode(b)?50:0
 return rank?rank+(/chs|zh[-_.]?hans|简体|简中/.test(b)?5:/cht|繁体|繁中/.test(b)?3:0):0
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
  if(!size||size>2097152)continue
  out.push({name:ent.name,file,id:fileId(file),score:subScore(movie,ent.name)})
 }
 return out.sort((a,b)=>b.score-a.score||a.name.localeCompare(b.name,'zh',{numeric:true}))
}
function subtitles(roots,x,pick){
 const all=tracks(roots,x)
 const auto=all[0]?.score?all[0]:null
 const chosen=pick==='auto'?auto:all.find(t=>t.id===pick)
 const result={files:all.map(({name,id})=>({name,id})),auto:auto?.id||''}
 if(chosen){
  const bytes=fs.readFileSync(chosen.file)
  if(bytes.length>2097152)throw Error('Subtitle too large')
  result.content=bytes.toString('base64');result.name=chosen.name
 }
 return result
}
module.exports.tracks=tracks
module.exports.subtitles=subtitles
module.exports.subScore=subScore
