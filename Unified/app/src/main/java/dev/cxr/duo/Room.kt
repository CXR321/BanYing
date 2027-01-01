package dev.cxr.duo

import android.content.Context
import android.net.Uri
import android.os.SystemClock.elapsedRealtime
import android.util.Log
import java.io.*
import java.net.*
import java.security.SecureRandom
import java.util.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.*
import kotlin.concurrent.thread

fun Uri.isShelfStream()=authority=="dev.cxr.byp.banying.progress" && pathSegments.firstOrNull()=="stream"
class Room(val context:Context,val host:Boolean=false):Closeable {
    companion object { @Volatile var active:Room?=null }
    private val expiry=android.os.Handler(android.os.Looper.getMainLooper())
    private val expire=Runnable{if(active===this)close()}
    @Volatile private var away=false
    @Volatile private var peerAway=false
    fun resumeStage(){
        expiry.removeCallbacks(expire)
        if(away){
            lastPacket=elapsedRealtime()
            away=false
            send("A 0")
        }
    }
    fun suspendStage(){
        mic=false
        if(closed)return
        expiry.removeCallbacks(expire)
        if(!away){away=true;send("A 1")}
        expiry.postDelayed(expire,3_600_000L)
    }
    @Volatile var film:Film?=null
        private set
    // Only the local stage is torn down while the room stays connected.
    var pickerResume:Pair<Int,Int>?=null
    var pickerMessage=""
    @Volatile var rtc:Rtc?=null
    @Volatile private var media:Pipe?=null
    @Volatile private var fetchingSince=0L
    @Volatile private var lastPacket=0L
    lateinit var invite:Invite
    private lateinit var tls:SSLContext
    private var listener:ServerSocket?=null
    private val sockets=ConcurrentHashMap.newKeySet<Socket>()
    private val limit=Semaphore(10)
    private val paired=AtomicBoolean()
    private val voiceBusy=AtomicBoolean()
    private val outgoing=ArrayBlockingQueue<String>(64)
    internal val canvases=RoomCanvas(this)
    internal fun optional(s:String)=connected && outgoing.remainingCapacity()>8 && outgoing.offer(s)
    internal fun wakeWriter(){if(outgoing.isEmpty())outgoing.offer("")}
    private val incoming=ArrayBlockingQueue<String>(128)
    // Timeline packets are full snapshots. A suspended stage has no consumer.
    internal data class Control(val message:String,val arrival:Long)
    private val latestState=java.util.concurrent.atomic.AtomicReference<Control?>()
    internal fun pollControl():Control?=incoming.poll()?.let{Control(it,elapsedRealtime())} ?: latestState.getAndSet(null)
    fun nextControl():String?=pollControl()?.message
    @Volatile var connected=false
    @Volatile var closed=false
    @Volatile var failure=""
    @Volatile var mic=false
    @Volatile var speaking=false
    @Volatile private var ticket=""
    private fun open(uri:Uri)=android.os.ParcelFileDescriptor.AutoCloseInputStream(
        context.contentResolver.openFileDescriptor(uri,"r") ?: error("无法读取影片"))
    @Volatile var guestEnabled=false
        private set
    @Volatile private var reverse:Pipe?=null
    private val selection=Any()
    @Volatile private var pending:Film?=null
    // A guest always makes the TLS connection, even when supplying the movie.
    // WebRTC reserves a separate SCTP stream so in-flight reads can drain.
    private fun ensureReverse(){
        val peer=rtc
        if(peer!=null){
            repeat(50){if(peer.reverseReady())return;Thread.sleep(100)}
            error("reverse not ready")
        }
        if(reverse?.closed==false)return
        val p=dial("guestMovie")
        reverse=p
        thread(name="DuoGuestServe"){runCatching{p.use{serve(it)}}}
    }
    internal fun publish(uri:Uri,base:Int=film?.id ?: 0,libraryId:String="",resumeSec:Int?=null,shelfVersion:String?=null,queue:List<SharedShelf.Episode> = emptyList()){
        check((host || guestEnabled) && connected)
        check(base==(film?.id ?: 0))
        val size=open(uri).use{
            val bytes=it.channel.size()
            require(bytes>0)
            // Do not replace a working film until the PC has served real bytes.
            if(uri.isShelfStream())require(bytes==uri.lastPathSegment?.toLongOrNull() && it.read()>=0)
            bytes
        }
        val cr=context.contentResolver
        val key=if(uri.isShelfStream())uri.pathSegments[1].take(8) else commentKey(videoName(cr,uri))
        if(key!=null && context.getSharedPreferences("cinema",0).getBoolean("dmAuto",true))dev.cxr.arc.syncComments(cr,key,true)
        val rawComments=key?.let{runCatching{
            cr.openInputStream(Uri.parse("content://dev.cxr.byp.banying.progress/dm/$key"))?.use{it.readNBytes(8388609)}
        }.onFailure{Log.w("Duo","comments unavailable",it)}.getOrNull()?.takeIf{it.size in 1..8388608}}
        // Only the supplying headset knows its own catalog ID. Never send it to the peer.
        val historyId=when{
            uri.isShelfStream()->uri.pathSegments[1]
            key!=null->libraryId.takeIf{it.startsWith(key) && it.length==36}?:key
            else->dev.cxr.arc.localKey(uri)
        }
        val start=resumeSec?:if(key!=null)dev.cxr.byp.banying.Watch.latest(context,key)?.let{
            it.optInt("sec").takeIf{sec->sec<it.optInt("total")*.98}
        }?:0 else dev.cxr.arc.localResume(context,uri)
        val dm=dev.cxr.byp.banying.attachSubtitle(context,uri,rawComments)
        check(connected && !closed)
        if(!host)ensureReverse()
        synchronized(selection){
            check(shelfVersion==null || shelf.current.revision==shelfVersion)
            check(!closed && base==(film?.id ?: 0) && pending==null)
            val f=Film(base+1,size,dm?.size ?: 0,uri,dm,historyId,start.coerceIn(0,86400)*1000,hasNext=queue.isNotEmpty())
            f.queue=queue;f.queueRevision=shelfVersion
            val flags=(if(uri.isShelfStream())" pan1" else "")+(if(f.hasNext)" next1" else "")
            if(host){
                film=f
                send("F ${f.id} $size ${f.dmSize}"+flags)
            }else{
                pending=f
                send("G ${f.id} $size ${f.dmSize} ${f.startMs}"+flags)
            }
        }
    }
    // Only the host allocates generations. A competing F supersedes a stale G.
    private fun acceptGuest(s:String)=synchronized(selection){
        val a=s.split(' ')
        val id=a[1].toInt()
        if(id!=(film?.id ?: 0)+1)return@synchronized
        val f=Film(id,a[2].toLong(),a[3].toInt(),startMs=a.getOrNull(4)?.toIntOrNull()?.coerceIn(0,86400000)?:0,pan=a.getOrNull(5)=="pan1",hasNext="next1" in a)
        require(f.size>0 && f.dmSize in 0..8388608 && media!=null)
        send("J $id")
        film=f
    }
    private fun confirmGuest(s:String)=synchronized(selection){
        val f=checkNotNull(pending)
        require(s=="J ${f.id}")
        film=f
        pending=null
    }
    private fun announce(s:String)=synchronized(selection){
        pending=null
        val a=s.split(' ')
        val next=Film(a[1].toInt(),a[2].toLong(),a[3].toInt(),pan=a.getOrNull(4)=="pan1",hasNext="next1" in a)
        require(next.id>(film?.id ?: 0) && next.size>0 && next.dmSize in 0..8388608)
        film=next
    }
    fun listen():Room{
        val id=Identity()
        tls=id.tls
        val server=tls.serverSocketFactory.createServerSocket(0)
        listener=server
        invite=Invite("127.0.0.1",server.localPort,id.pin,(1..10).map{rng.nextInt(10)}.joinToString(""))
        if(closed){server.close();error("已退出")}
        thread(name="DuoListener"){
            while(!closed)try {
                val s=server.accept() as SSLSocket
                if(!limit.tryAcquire()){s.close();continue}
                sockets.add(s)
                thread(name="DuoPeer"){
                    try{
                        s.soTimeout=6000;s.tcpNoDelay=true
                        s.startHandshake();if(!closed)Pipe(s).use { accept(it,s) }
                    }catch(e:Exception){if(!closed)Log.d("Duo","channel ended: "+e.javaClass.simpleName)}
                    finally{sockets.remove(s);runCatching{s.close()};limit.release()}
                }
            }catch(e:IOException){if(!closed)fail("监听中断")}
        }
        return this
    }
    private val rng=SecureRandom()
    private fun accept(p:Pipe,s:SSLSocket){
        val kind=p.input.readUTF()
        val auth=p.input.readUTF()
        if(kind=="control5"){
            if(auth!=invite.code || !paired.compareAndSet(false,true))return
            ticket=UUID.randomUUID().toString()
            try{
                p.write("TY5|$ticket")
                s.soTimeout=0 // control heartbeat owns the idle deadline after authentication
                control(p)
            }finally{if(!closed)fail("访客已离开")}
        }else if(connected && ticket.isNotBlank() && auth==ticket){
            when(kind){
                "guestMovie" -> {
                    s.soTimeout=12000
                    media?.close()
                    media=p
                    p.write("ok")
                    while(!closed && !p.closed)Thread.sleep(500)
                }
                "movie" -> {
                    s.soTimeout=120000
                    p.write("ok")
                    serve(p)
                }
                "voice" -> if(voiceBusy.compareAndSet(false,true)){
                    try{p.write("ok");voice(p)}finally{voiceBusy.set(false)}
                }
            }
        }
    }
    fun join(info:Invite):Room {
        invite=info;tls=info.client()
        val p=dial("control5")
        thread(name="DuoControl"){p.use{control(it)}}
        thread(name="DuoVoice"){
            while(!closed){
                if(connected)runCatching { dial("voice").use { voice(it) } }
                Thread.sleep(1500)
            }
        }
        return this
    }
    fun dial(kind:String):Pipe{
        check(!closed)
        val s=tls.socketFactory.createSocket() as SSLSocket
        sockets.add(s)
        try{
            s.soTimeout=10000;s.tcpNoDelay=true
            s.connect(InetSocketAddress(invite.address,invite.port),7000)
            s.startHandshake()
            val p=Pipe(s)
            p.write(kind);p.write(if(kind=="control5")invite.code else ticket)
            val response=p.input.readUTF()
            if(kind=="control5"){
                require(response.startsWith("TY5|"))
                ticket=response.substringAfter("|")
            }else require(response=="ok")
            if(kind=="guestMovie" || kind=="control5")s.soTimeout=0
            sockets.removeIf { it.isClosed }
            return p
        }catch(e:Exception){sockets.remove(s);s.close();throw e}
    }
    private val videoWriters=java.util.concurrent.atomic.AtomicInteger()
    internal val sendingMovie get()=videoWriters.get()>0
    // Reuse the authenticated media channel. Never replace the Film or reset its clock.
    @JvmName("shareTrack")
    internal fun shareTrack(f:Film,data:ByteArray){
        if(f!==film || f.uri==null || data.size !in 1..8388608)return
        val rev=(f.subtitles.value?.revision?:0)+1
        f.subtitles.value=SubChange(rev,data.size,data)
        send("V sub ${f.id} $rev ${data.size}")
    }
    private fun receiveTrack(msg:String){
        val f=film?.takeIf{it.uri==null}?:return
        val a=msg.split(' ')
        if(a.size!=5 || a[2]!=f.id.toString())return
        val rev=a[3].toIntOrNull()?:return
        val size=a[4].toIntOrNull()?:return
        if(rev>(f.subtitles.value?.revision?:0) && size in 1..8388608)
            f.subtitles.value=SubChange(rev,size)
    }
    @JvmName("fetchTrack")
    internal fun fetchTrack(f:Film,change:SubChange):org.json.JSONObject{
        val bytes=ByteArray(change.size)
        var start=0
        while(start<bytes.size){
            check(f.subtitles.value===change)
            val chunk=ByteArray(minOf(SUB_PAGE,bytes.size-start))
            fetch(f,subOffset(change.revision,start/SUB_PAGE),chunk,chunk.size)
            chunk.copyInto(bytes,start)
            start+=chunk.size
        }
        return org.json.JSONObject(String(bytes,Charsets.UTF_8)).getJSONObject("externalSub")
    }
    private fun serve(p:Pipe){
        var file:FileInputStream?=null
        var id=-1
        val block=ByteArray(65536)
        try{
            while(!closed){
                val gen=p.input.readInt()
                val offset=p.input.readLong()
                val length=p.input.readInt()
                // Media requests can arrive before J on the independent control stream.
                val f=film?.takeIf{it.id==gen} ?: pending?.takeIf{it.id==gen}
                if(f?.uri==null){p.output.writeInt(0);p.output.flush();continue}
                videoWriters.incrementAndGet()
                try{
                    if(offset<=-2L){
                        require(length in 1..SUB_PAGE)
                        val token=-(offset+2L)
                        val entry=f.subtitles.value
                        val bytes=entry?.payload
                        val at=(token%256).toInt()*SUB_PAGE
                        p.output.writeInt(length)
                        // Finish stale responses so rapid switching preserves media framing.
                        if(bytes!=null && token/256==entry.revision.toLong() && at+length<=bytes.size)
                            p.output.write(bytes,at,length)
                        else p.output.write(ByteArray(length))
                    }else if(offset==-1L){
                        require(length==f.dmSize && length>0)
                        p.output.writeInt(length);p.output.write(checkNotNull(f.comments))
                    }else{
                        require(length in 1..524288 && offset>=0 && offset<=f.size-length)
                        if(id!=gen){file?.close();file=open(checkNotNull(f.uri));id=gen}
                        val input=checkNotNull(file)
                        input.channel.position(offset)
                        p.output.writeInt(length)
                        var left=length
                        while(left>0){
                            val n=input.read(block,0,minOf(block.size,left))
                            if(n<=0)throw EOFException()
                            p.output.write(block,0,n);left-=n
                        }
                    }
                    p.output.flush()
                }finally{videoWriters.decrementAndGet()}
            }
        }finally{file?.close()}
    }
    // Media3 interrupts extractors on seek. Finish reading every response on a
    // dedicated thread so a cancelled page cannot shift the next frame header.
    private val requests=java.util.concurrent.Executors.newSingleThreadExecutor{Thread(it,"DuoPages")}
    fun fetch(f:Film,offset:Long,bytes:ByteArray,n:Int){
        try{
            requests.submit(Runnable{readPage(f,offset,bytes,n)}).get()
        }catch(e:InterruptedException){
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Read cancelled")
        }catch(e:java.util.concurrent.ExecutionException){throw IOException(e.cause)}
        catch(e:java.util.concurrent.RejectedExecutionException){throw IOException("Closed",e)}
    }
    private fun readPage(f:Film,offset:Long,bytes:ByteArray,n:Int){
        for(i in 0..1){
            if(closed || f!==film)throw IOException("影片已切换")
            try{
                val p=media ?: if(host)throw IOException("访客片源已断开") else dial("movie").also{media=it}
                fetchingSince=elapsedRealtime()
                p.output.writeInt(f.id);p.output.writeLong(offset);p.output.writeInt(n);p.output.flush()
                if(p.input.readInt()!=n)throw IOException("片源已失效")
                p.input.readFully(bytes,0,n)
                return
            }catch(e:Exception){
                if(rtc!=null || f!==film)throw IOException(e)
                media?.close();media=null
                if(i==1)throw IOException(e)
            }finally{fetchingSince=0L}
        }
    }
    fun prepareRtc(offer:String?=null):String{
        val peer=Rtc(context);rtc=peer
        if(closed){peer.close();error("closed")}
        return peer.describe(offer)
    }
    fun attachRtc(answer:String?=null){
        val peer=checkNotNull(rtc)
        if(answer!=null)peer.answer(answer)
        val lanes=peer.waitOpen()
        media=lanes[if(host)3 else 1]
        thread(name="DuoRtcServe"){
            runCatching{serve(lanes[if(host)1 else 3])}.onFailure{if(!closed)fail("影片通道中断")}
        }
        thread(name="DuoRtcVoice"){voice(lanes[2])}
        thread(name="DuoRtcControl"){control(lanes[0])}
    }
    // One pending sample per direction, never enqueue a trail behind playback commands.
    private val aimOut=java.util.concurrent.atomic.AtomicReference<String?>(null)
    @Volatile var friendAim:PeerAim?=null
        private set
    fun point(id:Int,uv:Mark?){
        if(!connected || closed || id!=film?.id)return
        val wire=if(uv==null)"H $id" else "H $id ${(uv.u*10000).toInt()} ${(uv.v*10000).toInt()}"
        if(aimOut.getAndSet(wire)==null)outgoing.offer("")
    }
    internal val shelf=SharedShelf()
    @Volatile internal var peerPage=""
    @Volatile private var requestId=""
    private val posterBusy=java.util.concurrent.atomic.AtomicBoolean()
    private val selecting=java.util.concurrent.atomic.AtomicBoolean()
    internal fun replaceShelf(rows:List<SharedShelf.Series>)=synchronized(selection){
        check(!closed)
        shelf.replace(rows)
    }
    internal fun queryShelf(query:org.json.JSONObject):String{
        val token=java.util.UUID.randomUUID().toString()
        requestId=token
        peerPage=""
        check(optional("V browse "+query.put("token",token)))
        return token
    }
    @Volatile internal var nextNotice=""
    internal fun advance(id:Int,remote:Boolean=false){
        val f=film?:return
        if(id!=f.id || !f.hasNext || closed)return
        if(f.uri==null){
            if(!remote)send("V advance $id")
            return
        }
        val ep=f.queue.firstOrNull()?:return
        if(!selecting.compareAndSet(false,true))return
        thread(name="RoomNext"){
            try{
                check(f.queueRevision==null || f.queueRevision==shelf.current.revision)
                publish(Uri.parse(ep.uri),id,ep.id,0,f.queueRevision,f.queue.drop(1))
            }catch(_:Exception){
                if(film===f){
                    nextNotice="下一话不可用，请检查片源或重新选片"
                    send("V unavailable $id")
                }
            }finally{selecting.set(false)}
        }
    }
    private fun libraryPacket(s:String){
        if(s.length>10000)return
        runCatching{
            if(s.startsWith("V result ")){
                val raw=s.drop(9)
                if(org.json.JSONObject(raw).getString("token")==requestId)peerPage=raw
                return
            }
            if(s.length>1024)return
            val q=org.json.JSONObject(s.drop(9))
            val token=q.getString("token").take(36)
            val view=shelf.current
            fun reply(body:org.json.JSONObject){
                optional("V result "+body.put("token",token).put("version",view.revision))
            }
            fun errorReply(message:String)=reply(org.json.JSONObject().put("error",message))
            val group=q.getInt("group")
            val version=q.optString("version")
            if(group==-2){
                val current=film
                val key=current?.progressId
                if(current?.id!=q.optInt("base") || key.isNullOrBlank())return errorReply("影片已更换")
                // Only disclose a row that is already in the active shared snapshot.
                for((index,series) in view.series.withIndex()){
                    val ep=series.episodes.indexOfFirst{it.id==key || key.length==8&&it.id.startsWith(key)}
                    if(ep>=0)return reply(org.json.JSONObject().put("group",index).put("title",series.title)
                        .put("episode",ep).put("anilist",series.anilist))
                }
                return errorReply("正在播放的影片不在对方共享片库中")
            }
            if(group>=0 && version!=view.revision)return errorReply("共享目录已变化，请刷新")
            if(q.optBoolean("poster")){
                val hash=view.series.getOrNull(group)?.episodes?.firstOrNull()?.poster.orEmpty()
                if(hash.isBlank() || !posterBusy.compareAndSet(false,true))return errorReply("海报不可用")
                thread(name="ShelfPoster"){
                    try{
                        val jpg=runCatching{dev.cxr.byp.banying.shelfPoster(context,hash)}.getOrDefault("")
                        if(shelf.current===view && connected)reply(org.json.JSONObject().put("image",jpg))
                    }finally{posterBusy.set(false)}
                }
            }else if(q.optBoolean("play")){
                val base=q.getInt("base")
                val ep=view.episode(version,group,q.getInt("index"))?:return errorReply("对方已停止共享或该集不可用")
                if(base!=(film?.id?:0))return errorReply("影片已更换，请重新选片")
                if(!selecting.compareAndSet(false,true))return errorReply("正在准备另一部影片")
                thread(name="PeerSelect"){
                    try{
                        publish(Uri.parse(ep.uri),base,ep.id,0,view.revision,view.series[group].episodes.drop(q.getInt("index")+1))
                        reply(org.json.JSONObject().put("accepted",true))
                    }catch(_:Exception){errorReply("投屏失败，请检查共享状态或对方的片源连接")}
                    finally{selecting.set(false)}
                }
            }else{
                val page=view.page(group,q.getInt("page"),q.optString("filter").take(50),
                    q.optBoolean("newest"),q.optBoolean("finishedLast"))
                val rows=org.json.JSONArray()
                for(row in page.rows)rows.put(org.json.JSONArray().put(row.index).put(row.label).put(row.count)
                    .put(group<0 && view.series[row.index].episodes.firstOrNull()?.poster?.isNotBlank()==true)
                    .put(if(group<0)view.series[row.index].anilist else 0))
                reply(org.json.JSONObject().put("total",page.total).put("rows",rows))
            }
        }.onFailure{Log.w("Duo","Invalid shelf message")}
    }
    fun send(message:String){
        if(connected && !outgoing.offer(message))fail("连接拥堵")
    }
    @Volatile var latency=0L
    private fun control(p:Pipe){
        if(closed)return
        lastPacket=elapsedRealtime();connected=true
        if(host)send("V guestMovie")
        thread(name="DuoWriter"){
            try{
                var ping=0L
                while(!closed){
                    val msg=outgoing.poll(500,TimeUnit.MILLISECONDS)
                    if(!msg.isNullOrEmpty())p.write(msg)
                    aimOut.getAndSet(null)?.let{p.write(it)}
                    if(outgoing.isEmpty())canvases.poll()?.let{p.write(it)}
                    val now=elapsedRealtime()
                    val waiting=fetchingSince
                    if(waiting!=0L && now-waiting>20000){fail("影片读取超时，请重新连接");return@thread}
                    if(now-lastPacket>(if(away || peerAway)3_600_000L else 16_000L)){fail("对方连接超时");return@thread}
                    if(now-ping>1000){p.write("?$now");ping=now}
                }
            }catch(e:Exception){p.close();if(!closed)fail("控制通道中断")}
        }
        try{
            while(!closed){
                val s=p.input.readUTF()
                lastPacket=elapsedRealtime()
                when(s.first()){
                    'A' -> peerAway=s=="A 1"
                    'V' -> if(s.startsWith("V advance "))s.drop(10).toIntOrNull()?.let{advance(it,true)}
                        else if(s=="V unavailable "+film?.id)nextNotice="下一话不可用，请检查片源或重新选片"
                        else if(s.startsWith("V browse ") || s.startsWith("V result "))libraryPacket(s) else if(!host && s=="V guestMovie")guestEnabled=true else if(s.startsWith("V sub ") && s.length<64)receiveTrack(s) else canvases.receive(s)
                    'G' -> if(host && s.length<64)acceptGuest(s)
                    'J' -> if(!host)confirmGuest(s)
                    'H' -> if(s.length<=32)friendAim=PeerAim.parse(s,film?.id,lastPacket)
                    'F' -> if(!host)announce(s)
                    '?'->send("!"+s.drop(1))
                    '!'->latency=((elapsedRealtime()-s.drop(1).toLong())/2).coerceIn(0,500)
                    else->if(s.length<100){
                        if(s.substringAfter(':').startsWith(if(host)"R " else "T "))latestState.set(Control(s,lastPacket))
                        else if(!incoming.offer(s))break
                    }
                }
            }
        }catch(_:Exception){}
        finally{if(!closed)fail("对方已离开或连接中断")}
    }
    @Volatile var voicePackets=0
    private fun voice(p:Pipe){
        try{Talk.run(this,p)}catch(e:Exception){Log.d("Duo","voice: "+e.javaClass.simpleName)}
        finally{speaking=false}
    }
    private fun fail(reason:String){failure=reason;close()}
    override fun close(){
        if(closed)return
        closed=true;connected=false;mic=false
        shelf.replace(emptyList());peerPage=""
        expiry.removeCallbacks(expire)
        if(active===this)active=null
        canvases.close()
        requests.shutdown()
        rtc?.close()
        thread(name="DuoClose"){
            runCatching{listener?.close()}
            sockets.forEach{runCatching{it.close()}}
        }
    }
}
