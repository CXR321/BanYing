package dev.cxr.duo

/** Local source identifiers never cross the room connection. */
internal class SharedShelf {
    data class Episode(val label:String,val id:String,val uri:String,val poster:String="")
    data class Series(val title:String,val episodes:List<Episode>,val downloaded:Long=0,val deprioritize:Boolean=false,val anilist:Int=0)
    data class Row(val index:Int,val label:String,val count:Int)
    data class Page(val total:Int,val rows:List<Row>)
    class Snapshot(val revision:String, val series:List<Series>){
        fun page(group:Int,page:Int,query:String,newest:Boolean=false,finishedLast:Boolean=false):Page{
            require(page in 0..4999)
            val start=page*16
            if(group>=0){
                val episodes=series[group].episodes
                return Page(episodes.size,(start until minOf(start+16,episodes.size)).map{Row(it,episodes[it].label,0)})
            }
            // Keep the stable source index for posters, episode lookup and playback.
            val hits=series.indices.filter{series[it].title.contains(query,true)}.toMutableList()
            if(newest||finishedLast)hits.sortWith(compareBy<Int>{finishedLast&&series[it].deprioritize}
                .thenByDescending{if(newest)series[it].downloaded else 0L})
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
