package dev.cxr.arc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.pico.spatial.core.ecs.VideoComponent
import com.pico.spatial.core.ecs.resource.SurfaceRenderTexture

internal data class VideoProbe(val mode:Decoder,val width:Int=0,val height:Int=0,val transfer:Int=0)

// Read only the bounded EBML prefix already fetched for codec selection.
// Descend through Segment / Tracks / TrackEntry / Video, skipping binary payloads.
internal fun videoProbe(bytes:ByteArray,count:Int):VideoProbe{
    val mode=decoder(bytes,count)
    fun octet(i:Int)=bytes[i].toInt() and 255
    var transfer=0
    var width=0
    var height=0
    var videoTrack=false
    val containers=intArrayOf(0x18538067,0x1654ae6b,0xae,0xe0,0x55b0)
    fun scan(start:Int,end:Int,level:Int):VideoProbe?{
        var pos=start

        while(pos<end){
            fun vint(id:Boolean):Long?{
                if(pos>=end)return null
                val first=octet(pos++)
                val length=Integer.numberOfLeadingZeros(first)-23
                if(length !in 1..(if(id)4 else 8)||pos+length-1>end)return null
                var v=(if(id)first else first and (255 ushr length)).toLong()
                repeat(length-1){v=(v shl 8)+octet(pos++)}
                return v
            }
            val id=vint(true)?.toInt()?:break
            val size=vint(false)?:break
            val next=pos+minOf(size,(end-pos).toLong()).toInt()
            if(level<containers.size&&id==containers[level]){
                if(level==2){transfer=0;width=0;height=0;videoTrack=false}
                scan(pos,next,level+1)?.let{return it}
            }else if(level==3&&id==0x63a2&&next-pos>=23&&octet(pos)==1){
                // HEVCDecoderConfigurationRecord. Some muxers only signal PQ in the SPS.
                if(transfer==0)transfer=hevcTransfer(bytes,pos,next)
            }else if(level==5&&id==0x55ba&&next-pos==1){
                transfer=when(octet(pos)){16->6;18->7;else->0}
            }else if(level==4&&(id==0xb0||id==0xba)&&size in 1L..4L&&next-pos==size.toInt()){
                var value=0
                for(i in pos until next)value=(value shl 8)+octet(i)
                if(id==0xb0)width=value else height=value
                videoTrack=true
            }
            pos=next
        }
        return if(level==3&&videoTrack&&width>0&&height>0)VideoProbe(mode,width,height,transfer) else null
    }
    return if(count>=4&&octet(0)==0x1a)scan(0,count,0)?:VideoProbe(mode) else VideoProbe(mode)
}

private fun hevcTransfer(b:ByteArray,start:Int,end:Int):Int{
    fun word(i:Int)=((b[i].toInt() and 255) shl 8) or (b[i+1].toInt() and 255)
    var i=start+23
    repeat(b[start+22].toInt() and 255){
        if(i+3>end)return 0
        val type=b[i].toInt() and 63
        val n=word(i+1)
        i+=3
        repeat(n){
            if(i+2>end)return 0
            val len=word(i);i+=2
            if(i+len>end)return 0
            if(type==33&&len>=8&&b[i].toInt() and 126==66){
                val t=runCatching{androidx.media3.container.NalUnitUtil.parseH265SpsNalUnit(b,i,i+len,null).colorTransfer}.getOrNull()
                return if(t==6||t==7)t else 0
            }
            i+=len
        }
    }
    return 0
}

internal class CinemaTarget(private val video:VideoComponent){
    var hdrOutput by androidx.compose.runtime.mutableStateOf("")
        private set
    private var renderer:AnimeRenderer?=null
    private var stopped:kotlinx.coroutines.CompletableDeferred<Unit>?=null
    suspend fun detach(){
        renderer?.close()
        renderer=null
        stopped?.await()
        stopped=null
    }
    suspend fun input(ctx:android.content.Context,probe:VideoProbe,output:android.view.Surface):android.view.Surface{
        hdrOutput=""
        if(probe.transfer==0||probe.width<=0||probe.height<=0)return output
        val mode=hdrPreference(ctx)
        val type=if(probe.transfer==7)android.view.Display.HdrCapabilities.HDR_TYPE_HLG else android.view.Display.HdrCapabilities.HDR_TYPE_HDR10
        val supported=runCatching{type in ctx.display!!.mode.supportedHdrTypes}.getOrDefault(false)
        val ratio=runCatching{ctx.display!!.hdrSdrRatio}.getOrDefault(1f)
        android.util.Log.i("BanHDR","mode=$mode display=$supported ratio=$ratio")
        if(supported && (mode==HdrMode.NATIVE || mode==HdrMode.AUTO && ratio>1f)){
            start(ctx,probe,output,true)?.let{
                hdrOutput=if(probe.transfer==7)"HLG 10 位" else "PQ 10 位"
                return it
            }
        }
        val mapped=start(ctx,probe,output,false)
        hdrOutput=if(mapped==null)"原始输出" else if(mode==HdrMode.NATIVE)"回退 SDR" else "转 SDR"
        return mapped?:output
    }
    private suspend fun start(ctx:android.content.Context,probe:VideoProbe,output:android.view.Surface,native:Boolean):android.view.Surface?{
        val ready=kotlinx.coroutines.CompletableDeferred<android.view.Surface>()
        val done=kotlinx.coroutines.CompletableDeferred<Unit>()
        val gpu=AnimeRenderer(ctx.assets,output,{ready.complete(it)},{},{
            android.util.Log.e("BanHDR","HDR output failed",it)
            ready.completeExceptionally(it)
        },{done.complete(Unit)},probe.height,probe,native)
        renderer=gpu
        stopped=done
        gpu.start()
        return try{ready.await()}catch(e:Exception){
            gpu.close()
            if(e is kotlinx.coroutines.CancellationException)throw e
            done.await()
            renderer=null
            null
        }
    }
    private var current:SurfaceRenderTexture?=null
    private var width=0
    private var height=0
    // Unknown dimensions (e.g. a trailing MP4 moov) only use a bootstrap
    // surface until the player reports its video format, before playback.
    fun select(source:VideoProbe,route:((android.view.Surface)->Unit)?=null):SurfaceRenderTexture{
        val known=source.width>0&&source.height>0
        val w=if(known)source.width else 640
        val h=if(known)source.height else 360
        require(w<=8192&&h<=8192&&w.toLong()*h<=8192L*4320){"Unsupported video size ${w}x$h"}
        val old=current
        if(old!=null&&width==w&&height==h)return old
        val mat=video.getVideoMaterial()
        val next=SurfaceRenderTexture(w,h,3).apply{toGlobal()}
        try{
            if(old!=null)mat.unbindSurfaceRenderTexture()
            mat.bindSurfaceRenderTexture(next)
            route?.invoke(checkNotNull(next.acquireSurface()))
        }catch(e:Exception){
            if(old!=null){
                runCatching{mat.unbindSurfaceRenderTexture()}
                mat.bindSurfaceRenderTexture(old)
            }
            next.close()
            throw e
        }
        current=next;width=w;height=h
        old?.close()
        android.util.Log.i("BanVideo","cinema target ${w}x$h mode=${source.mode}")
        return next
    }
    fun confirm(w:Int,h:Int,mode:Decoder,route:(android.view.Surface)->Unit):SurfaceRenderTexture{
        if(renderer!=null||w<=0||h<=0)return checkNotNull(current)
        return runCatching{select(VideoProbe(mode,w,h),route)}.getOrElse{
            android.util.Log.e("BanVideo","Cannot resize native output",it)
            checkNotNull(current)
        }
    }
    fun close(){
        val old=current
        current=null
        renderer?.close()
        val done=stopped
        if(done==null)old?.close() else done.invokeOnCompletion{old?.close()}
    }
}
