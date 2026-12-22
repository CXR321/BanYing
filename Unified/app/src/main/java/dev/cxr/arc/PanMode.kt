package dev.cxr.arc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import androidx.compose.runtime.*
import dev.cxr.byp.banying.PanLink
import kotlinx.coroutines.*
import org.json.JSONObject
import dev.cxr.duo.RemoteMovie
import dev.cxr.duo.isShelfStream
import java.security.MessageDigest
import kotlin.math.abs

internal data class PanShot(val start:Double,val end:Double,val fps:Double,val axis:Int,
    val people:Boolean,val key:String,val offsets:FloatArray,val matrix:FloatArray,val gain:ByteArray) {
    fun position(ms:Double):Float {
        val n=((ms-start)*fps*.003).coerceIn(0.0,offsets.lastIndex.toDouble())
        val i=n.toInt()
        return offsets[i]+(offsets[minOf(i+1,offsets.lastIndex)]-offsets[i])*(n-i).toFloat()
    }
    companion object {
        fun parse(data:ByteArray,people:Boolean):List<PanShot>{
            require(data.size in 1..2000000)
            val root=JSONObject(data.toString(Charsets.UTF_8))
            require(root.getInt("version")==1)
            val list=root.getJSONArray("shots")
            require(list.length()<=300)
            return List(list.length()){ i->
                val obj=list.getJSONObject(i)
                fun values(name:String,size:Int):FloatArray {
                    val arr=obj.getJSONArray(name)
                    require(arr.length() in 1..size)
                    return FloatArray(arr.length()){arr.getDouble(it).toFloat().also{v->require(v.isFinite())}}
                }
                PanShot(obj.getDouble("start"),obj.getDouble("end"),obj.getDouble("fps"),obj.getInt("axis"),
                    obj.getBoolean("person"),obj.getString("sha"),values("offset",1200),values("matrix",40),
                    Base64.decode(obj.getString("gain"),Base64.DEFAULT)).apply {
                    require(start>=0 && end-start in 600.0..16000.0 && fps in 23.95..24.05 && axis in 0..1)
                    require(key.matches(Regex("[a-f0-9]{64}")) && matrix.size==40 && (gain.isEmpty()||gain.size==32400))
                    require(abs(offsets.lastIndex-(end-start)*fps*.003)<.01 && offsets.all{it in 0f..1801f})
                }
            }.filter{people || !it.people}
        }
    }
}
private fun digest(data:ByteArray)=MessageDigest.getInstance("SHA-256").digest(data).joinToString(""){"%02x".format(it)}
private class PanSource(val ctx:Context,val uri:Uri?,val remote:RemoteMovie?) {
    fun bytes(name:String,ms:Int):ByteArray{
        if(remote!=null)return remote.canvas(name,ms)
        val id=uri?.takeIf{it.isShelfStream()}?.pathSegments?.getOrNull(1)?:return byteArrayOf()
        return PanLink.fetch(ctx,id,name,ms)
    }
    fun image(shot:PanShot,ms:Int):Bitmap{
        val data=bytes(shot.key+".png",ms)
        require(digest(data)==shot.key)
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(data,0,data.size,bounds)
        require(bounds.outWidth in 2176..5800 && bounds.outHeight in 1336..5000 &&
            bounds.outHeight*bounds.outWidth<=11000000)
        return checkNotNull(BitmapFactory.decodeByteArray(data,0,data.size))
    }
}

internal class PanMode(ctx:Context){
    private val prefs=ctx.getSharedPreferences("cinema",0)
    var mode by mutableIntStateOf(prefs.getInt("canvasPan",0).coerceIn(0,2))
        private set
    private var status by mutableStateOf("")
    private var stream by mutableStateOf(false)
    val label get()=if(!stream)"插帧 · 仅串流" else when(mode){0->"插帧 关";1->"风景插帧";else->"含静态人物"}+if(mode==0)"" else status
    fun cycle(){
        if(!stream)return
        mode=(mode+1)%3
        prefs.edit().putInt("canvasPan",mode).apply()
        status=""
    }
    @Composable fun follow(ctx:Context,uri:Uri?,anime:AnimeMode,ready:Boolean,playing:Boolean,rate:Float,remote:RemoteMovie?=null,now:()->Int){
        val play by rememberUpdatedState(playing)
        val speed by rememberUpdatedState(rate)
        val clock by rememberUpdatedState(now)
        LaunchedEffect(mode,uri,remote,ready,anime){
            stream=uri?.isShelfStream()==true || remote?.hasCanvasSource==true
            status=""
            if(!stream || mode==0 || !ready)return@LaunchedEffect
            if(!anime.supported){status=" · 原片";return@LaunchedEffect}
            val source=PanSource(ctx,uri,remote)
            val people=mode==2
            var shots=listOf<PanShot>()
            var current:PanShot?=null
            var requested=-1
            var last=-1
            var lastTime=0L
            var refresh=0L
            var gpu=false
            val ahead=if(remote!=null)34000 else 9000
            val sync=OverlayClock()
            // Loading is independent of the display clock, including during a seek.
            var query:Deferred<List<PanShot>>?=null
            var image:Deferred<Bitmap?>?=null
            var loading:PanShot?=null
            var missed:String?=null
            var prior=-1
            var lastView=0L
            try{
                while(isActive){
                    val raw=clock().coerceAtLeast(0)
                    val tick=SystemClock.elapsedRealtime()
                    if(raw!=last){last=raw;lastTime=tick}
                    val moving=play && tick-lastTime<320
                    val ms=sync.position(raw,moving,speed)
                    if(prior>=0 && abs(raw-prior)>1500){
                        refresh=0L
                        missed=null
                        if(loading!=null && (ms<loading.start-ahead-1000 || ms>=loading.start)){
                            image?.cancel();image=null;loading=null
                        }
                    }
                    prior=raw
                    if(current!=null && (ms<current.start-ahead-1000 || ms>=current.end)){
                        anime.canvas(null,null);current=null
                    }
                    if(image?.isCompleted==true){
                        val pic=image.await()
                        val s=checkNotNull(loading)
                        image=null;loading=null
                        if(pic!=null && ms>=s.start-ahead-1000 && ms<s.start-(if(anime.viaVlc && !anime.available)2000 else 120) && (play || !anime.viaVlc || anime.available)){
                            if(!gpu){anime.smooth(true);gpu=true}
                            lastView=tick
                            anime.canvas(s,pic)
                            current=s
                            Log.i("BanPan","canvas ready start=${s.start} remote=${remote!=null}")
                        }else{
                            pic?.recycle()
                            if(pic==null)missed=s.key
                        }
                    }
                    if(query?.isCompleted==true){
                        val result=query.await()
                        query=null
                        if(abs(ms-requested)<30000)shots=result
                    }
                    val next=shots.firstOrNull{ms>=it.start-ahead && ms<it.start-(if(anime.viaVlc && !anime.available)2200 else 350) && it.key!=missed}
                    if(current==null && next!=null && image==null && query==null && (play || !anime.viaVlc || anime.available)){
                        loading=next
                        image=async{
                            try{runInterruptible(Dispatchers.IO){source.image(next,ms)}}
                            catch(e:CancellationException){throw e}
                            catch(e:Exception){Log.i("BanPan","canvas skipped: ${e.javaClass.simpleName}");null}
                        }
                    }
                    if(query==null && image==null && (tick>=refresh || abs(ms-requested)>30000)){
                        requested=ms;refresh=tick+12000;missed=null
                        query=async{
                            try{runInterruptible(Dispatchers.IO){PanShot.parse(source.bytes("index.json",ms),people)}}
                            catch(e:CancellationException){throw e}
                            catch(_:Exception){emptyList()}
                        }
                    }
                    val drawing=current!=null && ms>=current.start && moving && anime.available
                    status=when{
                        drawing->" · 播放"
                        current!=null->" · 就绪"
                        image!=null->" · 预载"
                        else->" · 原片"
                    }
                    if(current!=null){
                        lastView=tick
                        anime.tick(ms,if(moving)speed else 0f)
                    }else if(gpu && !anime.viaVlc && tick-lastView>4000){
                        // Avoid leaving an unnecessary 4K copy pass running.
                        // Reconnecting VLC mid-play would force an extra seek.
                        anime.smooth(false);gpu=false
                    }
                    delay(if(current!=null && play)24 else 130)
                }
            }finally{if(gpu){anime.canvas(null,null);anime.smooth(false)}}
        }
    }
}
