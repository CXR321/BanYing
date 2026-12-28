package dev.cxr.duo

/** Local source identifiers never cross the room connection. */
internal class SharedShelf {
    data class Episode(val label:String,val id:String,val uri:String,val poster:String="")
    data class Series(val title:String,val episodes:List<Episode>)
    data class Row(val index:Int,val label:String,val count:Int)
    data class Page(val total:Int,val rows:List<Row>)
    class Snapshot(val revision:String, val series:List<Series>){
        fun page(group:Int,page:Int,query:String):Page{
            require(page in 0..4999)
            val start=page*16
            if(group>=0){
                val episodes=series[group].episodes
                return Page(episodes.size,(start until minOf(start+16,episodes.size)).map{Row(it,episodes[it].label,0)})
            }
            val hits=series.indices.filter{series[it].title.contains(query,true)}
            return Page(hits.size,(start until minOf(start+16,hits.size)).map{
                val i=hits[it]
                Row(i,series[i].title,series[i].episodes.size)
            })
        }
        fun episode(version:String,group:Int,index:Int):Episode? =
            if(version==revision)series.getOrNull(group)?.episodes?.getOrNull(index) else null
    }
    @Volatile var current=Snapshot("",emptyList())
        private set
    fun replace(series:List<Series>){
        current=Snapshot(java.util.UUID.randomUUID().toString(),series)
    }
}
