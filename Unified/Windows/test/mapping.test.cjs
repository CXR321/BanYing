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
test('desktop hints join translated releases, recover dated films and ignore mislabeled promos',()=>{
 const rows=['[A] Mystery Alpha - 01 [1080p]','[B] 不同名称 - 02 [1080p]','OVA 2008-09-26; BD_1080P_h265_flac','K-ON. Film (2011-12-03); 1080_h264_flac','[A] Title [NCED01]','[A] Title [PV01]'].map((n,i)=>({id:String(i),path:n+'.mkv',aid:i<2?'a':'b',title:'测试动画',anilist:i<2?99123:99124,ep:'第'+(i+1)+'话',eid:100+i}))
 build(rows)
 assert.equal(rows[0].banying.aid,rows[1].banying.aid)
 assert.equal(rows[2].banying.episodeNo,3)
 assert.ok(rows[3].banying)
 assert.ok(rows.slice(4).every(x=>!x.banying))
})
test('Spirit Circle offline release name, Chinese and Japanese point to one series',()=>{
 const [ep]=files('[Nekomoe kissaten][Spirit Circle][02][1080p][JPSC]')
 assert.equal(ep.title,'魂环');assert.equal(ep.bgm,718694)
 assert.equal(ep.anilist,219548);assert.equal(ep.episodeNo,2)
 assert.match(ep.aliases,/Spirit Circle/);assert.match(ep.aliases,/スピリットサークル/)
})
test('lookup by matched external ID supports unlisted aliases, and flat sign separates seasons',()=>{
 const [a,b]=files('[DMG] 冴えない彼女の育てかた 第00話「A」','[DMG] 冴えない彼女の育てかた♭ 第00話「B」')
 assert.notEqual(a.aid,b.aid)
 const x={path:'[G] Unknown localized name - 01.mkv',title:'localized',aid:'123',anilist:219548,ep:'第1话',eid:125}
 build([x]);assert.equal(x.banying.title,'魂环');assert.equal(x.banying.bgm,718694)
})
