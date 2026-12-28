'use strict'
// Rebuild with node tools/prepare-index.cjs path/to/bangumi-data/dist/data.json path/to/anime-offline-database-minified.json.zst
const fs=require('node:fs'),z=require('node:zlib'),path=require('node:path')
const list=JSON.parse(fs.readFileSync(process.argv[2])).items
const aod=JSON.parse(z.zstdDecompressSync(fs.readFileSync(process.argv[3])))
function write(file,source,rows){
 fs.writeFileSync(path.join(__dirname,'..',file),z.gzipSync(JSON.stringify({source,rows}),{level:9}))
 console.log(file,rows.length)
}
const site=(x,key)=>Number(x.sites.find(y=>y.site===key)?.id)||0
write('calendar.gz','bangumi-data 0.3.242 (CC BY 4.0), https://github.com/bangumi-data/bangumi-data',
 list.map(x=>[site(x,'aniList'),site(x,'bangumi'),x.type,Number(x.begin?.slice(0,10).replaceAll('-',''))||0,x.title,x.titleTranslate['zh-Hans']?.[0]||'',...new Set(Object.values(x.titleTranslate).flat())]))
const names=[]
for(const x of aod.data){
 const id=x.sources.find(s=>s.startsWith('https://anilist.co/anime/'))?.split('/').pop()
 if(!Number(id)||!['TV','MOVIE','ONA','OVA'].includes(x.type))continue
 names.push([+id,x.type,x.animeSeason.year,x.status==='FINISHED'?x.episodes:0,x.title,...x.synonyms.filter(n=>/[a-zA-Z\u3040-\u9fff]/.test(n)&&n.length<=140)])
}
write('aliases.gz',aod.repository+' '+aod.lastUpdate+' '+aod.license.name,names)
