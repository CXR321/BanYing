package dev.cxr.duo

import android.util.Base64
import dev.cxr.byp.banying.PanLink
import java.util.concurrent.*
import java.util.concurrent.atomic.*

// Both room transports support V extensions. Older peers ignore them.
// Only one response can be in flight. Timeline, ping and laser always go first.
internal class RoomCanvas(private val room:Room) {
    // The PNG request can arrive while the index task is returning.
    private val work=ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,ArrayBlockingQueue<Runnable>(1),
        ThreadFactory{job->Thread(job,"DuoCanvas").apply{priority=Thread.MIN_PRIORITY}},
        ThreadPoolExecutor.DiscardPolicy())
    private val sequence=AtomicInteger()
    private val packetBytes=9216
    @Volatile private var sending=0
    @Volatile private var acknowledged=0
    private val packet=ArrayBlockingQueue<String>(1)
    private class Reply(val id:Int,val token:Int,val limit:Int){
        val done=CompletableFuture<ByteArray>()
        var data:ByteArray?=null
        var cursor=0
    }
    private val active=AtomicReference<Reply?>()
    fun request(f:Film,name:String,ms:Int):ByteArray{
        if(!f.pan || f.uri!=null || room.film!==f || room.closed)return byteArrayOf()
        val r=Reply(f.id,sequence.incrementAndGet(),if(name=="index.json")2000000 else 15000000)
        if(!active.compareAndSet(null,r))return byteArrayOf()
        try{
            if(!room.optional("V pan ${f.id} ${r.token} $ms $name"))return byteArrayOf()
            return r.done.get(if(name=="index.json")6L else 40L,TimeUnit.SECONDS)
        }finally{active.compareAndSet(r,null)}
    }
    fun poll():String?=packet.poll()
    fun receive(s:String){
        if(!s.startsWith("V pan ") && !s.startsWith("V pic ") && !s.startsWith("V ack "))return
        val a=s.split(' ',limit=7)
        val f=room.film?:return
        if(a.getOrNull(2)?.toIntOrNull()!=f.id)return
        val token=a.getOrNull(3)?.toIntOrNull()?:return
        if(a[1]=="ack"){
            val at=a.getOrNull(4)?.toIntOrNull()?:return
            if(token==sending && at in acknowledged..15000000)acknowledged=at
            return
        }
        if(a[1]=="pic"){
            val r=active.get()?:return
            if(r.id!=f.id || r.token!=token || r.done.isDone)return
            try{
                val size=a[4].toInt()
                if(size==0){r.done.complete(byteArrayOf());return}
                require(size in 1..r.limit && a[5].toInt()==r.cursor && a[6].length<=16384)
                val buf=r.data?:ByteArray(size).also{r.data=it}
                val part=Base64.decode(a[6],Base64.NO_WRAP)
                require(buf.size==size && part.isNotEmpty() && r.cursor+part.size<=size)
                part.copyInto(buf,r.cursor)
                r.cursor+=part.size
                if(r.cursor==size)r.done.complete(buf)
                else if(r.cursor%(packetBytes*2)==0)room.optional("V ack ${f.id} $token ${r.cursor}")
            }catch(_:Exception){r.done.complete(byteArrayOf())}
            return
        }
        val uri=f.uri?.takeIf{it.isShelfStream()}?:return
        val ms=a.getOrNull(4)?.toIntOrNull()?.takeIf{it in 0..86400000}?:return
        val name=a.getOrNull(5)?:return
        if(s.length>125 || work.isShutdown)return
        work.execute{
            try{
                if(room.closed || room.film!==f)return@execute
                val data=runCatching{PanLink.fetch(room.context,uri.pathSegments[1],name,ms)}.getOrNull()?:byteArrayOf()
                val header="V pic ${f.id} $token ${data.size}"
                if(data.isEmpty()){room.optional(header);return@execute}
                acknowledged=0
                sending=token
                val deadline=android.os.SystemClock.elapsedRealtime()+38000
                for(i in data.indices step packetBytes){
                    // At most four slices ahead of the receiver. Yield during
                    // video reads, never wait for an optional reply on a room thread.
                    val start=android.os.SystemClock.elapsedRealtime()
                    while(room.sendingMovie || i-acknowledged>=packetBytes*4){
                        if(room.closed || room.film!==f || android.os.SystemClock.elapsedRealtime()-start>1800)return@execute
                        Thread.sleep(8)
                    }
                    if(room.closed || room.film!==f || android.os.SystemClock.elapsedRealtime()>deadline)break
                    val payload=Base64.encodeToString(data,i,minOf(packetBytes,data.size-i),Base64.NO_WRAP)
                    if(!packet.offer("$header $i $payload",2,TimeUnit.SECONDS))break
                    room.wakeWriter()
                    if(i+packetBytes<data.size)Thread.sleep(if(room.latency>100)40 else 22)
                }
            }catch(_:InterruptedException){}
        }
    }
    fun close(){
        work.shutdownNow()
        active.getAndSet(null)?.done?.complete(byteArrayOf())
        packet.clear()
    }
}
