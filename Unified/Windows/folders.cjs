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
