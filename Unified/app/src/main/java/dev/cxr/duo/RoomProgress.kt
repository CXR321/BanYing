package dev.cxr.duo

// A remote film has no local key, even when the receiver is the room host.
internal class RoomProgress(private val write:(String,Int,Int)->Unit){
    private var key:String?=null
    private var lastSec=-1
    private var lastWrite=0L
    private var started=false
    private var finished=false
    fun select(localKey:String?){
        key=localKey;lastSec=-1;lastWrite=0;started=false;finished=false
    }
    fun sample(ms:Int,duration:Int,running:Boolean,now:Long,flush:Boolean=false,ended:Boolean=false){
        val id=key?:return
        if(duration<=0)return
        if(running && !ended) {
            if(finished && ms<duration*.9)finished=false
            started=true
        }
        if(!started || finished)return
        val total=((duration+999L)/1000).toInt()
        val sec=if(ended)total else (ms/1000).coerceAtMost(total)
        if(ended)finished=true
        if(sec<=0 || lastSec==sec)return
        if(!ended && !flush && running && now-lastWrite<5000)return
        write(id,sec,total)
        lastWrite=now;lastSec=sec
    }
}
