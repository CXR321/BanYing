const test=require('node:test'),assert=require('node:assert/strict')
const {build}=require('../mapping.cjs')
function files(...titles){
 const rows=titles.map((t,i)=>({path:t+'.mkv',id:String(i),aid:'legacy',title:'错配',anilist:123,eid:999,pic:'a'.repeat(40)}))
 build(rows)
 for(const r of rows){assert.equal(r.title,'错配');assert.equal(r.aid,'legacy');assert.equal(r.eid,999);assert.ok(!r.banying?.path)}
 return rows.map(x=>x.banying)
}
test('offline metadata and independent season matching never inherit a wrong legacy cover',()=>{
 const [end,next,menu]=files('[VCB] Sangatsu no Lion [22]','[VCB] Sangatsu no Lion [23]','[VCB] Sangatsu no Lion [Menu01]')
 assert.equal(end.anilist,21366);assert.equal(next.anilist,98478);assert.equal(next.fileEpisode,23)
 assert.equal(next.episodeNo,1);assert.ok(!next.pic);assert.ok(!menu)
})
test('punctuation separates sequels and incomplete explicitly tagged seasons keep local numbering',()=>{
 const [a,b,c,d]=files('[A] Gochuumon wa Usagi Desuka？ [01]','[B] Gochuumon wa Usagi Desuka？？ [01]','[Group] 怪獸 8 號 第二季 - 13','[Group] 怪獸 8 號 第二季 - 02')
 assert.equal(a.anilist,20517);assert.equal(b.anilist,21034)
 assert.equal(c.anilist,178754);assert.equal(d.episodeNo,2)
})
test('numbered seasons and split cour preserve the original release number',()=>{
 const [a,b,c]=files('[A] 怪獸 8 號 第二季 - 13','[B] 夜櫻家大作戰 第二季 - 20','[B] Kobayashi-san Chi no Maid Dragon S [Minidora Ex04]')
 assert.equal(a.episodeNo,1);assert.equal(b.episodeNo,8);assert.equal(b.fileEpisode,20)
 assert.equal(c.special,true);assert.ok(!c.episodeNo)
})
test('a split anthology film needs title and segment evidence; keep three playable files',()=>{
 const rows=files('GROTESQQQUE.S01E01.AELIENS.1080p.NF','GROTESQQQUE.S01E02.YOROSHIKUGirl.1080p.NF','GROTESQQQUE.S01E03.NOCTURNE.NUIT.GROTESQUE.1080p.NF')
 assert.deepEqual(rows.map(x=>x.episodeNo),[1,2,3])
 assert.ok(rows.every(x=>x.bgm===502499&&x.anilist===178972&&x.title==='GROTESQQQUE -怪异-'))
 assert.equal(files('GROTESQQQUE.S01E01.Unknown.1080p','GROTESQQQUE.S01E02.Unknown.1080p')[0].bgm,undefined)
})
