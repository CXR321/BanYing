const test=require('node:test'),assert=require('node:assert/strict')
const {parse,match,decorate}=require('../series.cjs')
test('split year, season and episode tags without treating the resolution as an episode',()=>{
 assert.deepEqual(parse('Drama.2026.EP06.1080p.WEB'),{title:'Drama',year:'2026',season:1,number:6})
 assert.equal(parse('Drama.S02E03.1080p').season,2)
 assert.equal(parse('Drama.1080p.WEB'),undefined)
 assert.equal(parse('EP03','[Group] Drama 2026 [WEB]').year,'2026')
})
test('do not guess from a partial name or ambiguous year',()=>{
 const q=parse('Drama.2026.EP01'),a={name:'Drama',name_cn:'剧',date:'2026-03-01'}
 assert.equal(match(q,[a]),a)
 assert.equal(match(q,[a,a]),null)
 assert.equal(match(q,[{...a,date:'2025'}]),null)
 assert.equal(match(q,[{...a,name:'Drama 2'}]),null)
})
test('unmatched files keep desktop identity and matched anime metadata wins',()=>{
 const rows=[{id:'first',aid:'folder-a',path:'d/Drama.2026.EP01.mkv'},{plain:true,id:'second',path:'d/Drama.2026.EP02.mkv'},{id:'third',eid:12,title:'Original',path:'d/Drama.2026.EP03.mkv'}]
 decorate(rows)
 assert.equal(rows[0].aid,rows[1].aid)
 assert.equal(rows[0].id,'first')
 assert.equal(rows[1].ep,'第 2 集')
 assert.equal(rows[2].title,'Original')
})
