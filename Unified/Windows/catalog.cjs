'use strict'
// Only a fresh, authorized filesystem scan may put a file in /list.
// Cached metadata never supplies a playback path or a writable provider ID.
const {createHash}=require('node:crypto')
const fingerprint=x=>createHash('sha256').update(JSON.stringify([x.path.toLowerCase(),x.size,x.stamp])).digest('hex')
function open(filename='work/catalog.sqlite'){
 const db=new (require('node:sqlite').DatabaseSync)(filename)
 db.exec(`PRAGMA busy_timeout=300;
 CREATE TABLE IF NOT EXISTS files(
  fingerprint TEXT PRIMARY KEY, media_id TEXT NOT NULL, work_id TEXT, episode_id TEXT,
  provider TEXT, resume TEXT);
 CREATE TABLE IF NOT EXISTS works(id TEXT PRIMARY KEY,title TEXT,cover TEXT);
 CREATE TABLE IF NOT EXISTS episodes(id TEXT PRIMARY KEY,work_id TEXT,label TEXT);
 CREATE TABLE IF NOT EXISTS candidates(fingerprint TEXT PRIMARY KEY,work_id TEXT,title TEXT,number INTEGER);
 CREATE TABLE IF NOT EXISTS active(fingerprint TEXT PRIMARY KEY);`)
 const lookup=db.prepare('SELECT * FROM files WHERE fingerprint=?')
 const save=db.prepare(`INSERT INTO files VALUES(?,?,?,?,?,?)
 ON CONFLICT(fingerprint) DO UPDATE SET media_id=excluded.media_id,work_id=excluded.work_id,
 episode_id=excluded.episode_id,provider=coalesce(excluded.provider,files.provider),resume=excluded.resume`)
 const work=db.prepare('INSERT OR REPLACE INTO works VALUES(?,?,?)')
 const episode=db.prepare('INSERT OR REPLACE INTO episodes VALUES(?,?,?)')
 const candidate=db.prepare('INSERT OR REPLACE INTO candidates VALUES(?,?,?,?)')
 const active=db.prepare('INSERT OR IGNORE INTO active VALUES(?)')
 const progress=db.prepare('UPDATE files SET resume=? WHERE fingerprint=?')
 function resume(v){
  return JSON.stringify({played:v.played,last:v.last,pos:v.pos,duration:v.duration})
 }
 function restore(rows){
  return rows.map(x=>{
   const prev=lookup.get(fingerprint(x))
   if(!prev)return x
   const v={...x}
   if(x.plain){
    v.id=prev.media_id
    if(prev.provider){
     const meta=JSON.parse(prev.provider)
     Object.assign(v,meta,{aid:meta.aid,imported:true})
    }
   }
   const last=JSON.parse(prev.resume)
   if(last.played>v.played&&(x.plain||x.id!==prev.media_id))Object.assign(v,last)
   return v
  })
 }
 function sync(rows,merge){
  db.exec('BEGIN IMMEDIATE')
  try{
   db.exec('DELETE FROM active')
   const shadow=rows.some(x=>x.banying)?null:require('./series.cjs').recognize(rows.map(x=>({path:x.path})))
   db.exec('DELETE FROM candidates')
   let i=0
   const seen=new Set()
   for(const x of rows){
    const hash=fingerprint(x),matched=!x.plain&&x.eid>0
    const guess=shadow?shadow[i++]:x.banying
    if(guess?.independent)candidate.run(hash,guess.aid,guess.title,guess.episodeNo??null)
    const wid=matched?'import-'+x.aid:x.imported?'import-'+x.aid:x.aid
    const eid=wid+':'+(x.episodeNo?'n'+x.episodeNo:matched?'d'+x.eid:x.imported?'d'+x.externalEpisode:x.id)
    const provider=matched?JSON.stringify({aid:x.aid,externalEpisode:x.eid,pic:x.pic,title:x.title,ep:x.ep,
     special:x.special,aliases:x.aliases,anilist:x.anilist,air:x.air,seenAt:x.seenAt,
     episodeTotal:x.episodeTotal,watched:x.watched,desktopSeen:x.desktopSeen}):null
    if(!seen.has(wid)){work.run(wid,x.title,x.pic||'');seen.add(wid)}
    episode.run(eid,wid,x.ep||x.name)
    save.run(hash,x.id,wid,eid,provider,resume(merge(x)))
    active.run(hash)
   }
   db.exec('COMMIT')
  }catch(e){db.exec('ROLLBACK');throw e}
 }
 function update(rows,ids,merge){
  for(const x of rows)if(ids.has(x.id))progress.run(resume(merge(x)),fingerprint(x))
 }
 return {restore,sync,update,close:()=>db.close()}
}
module.exports={open}
if(require.main===module){
 const cfg=JSON.parse(require('fs').readFileSync('work/config.json','utf8'))
 require('./folders.cjs').collect(cfg.libraries,[]).then(rows=>{
  require('./mapping.cjs').build(rows)
  const grouped=rows.map(x=>x.banying).filter(Boolean)
  console.log([rows.length,new Set(grouped.map(x=>x.aid)).size,grouped.length].join(','))
 })
}
