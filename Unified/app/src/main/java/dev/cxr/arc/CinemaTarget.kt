package dev.cxr.arc

import com.pico.spatial.core.ecs.VideoComponent
import com.pico.spatial.core.ecs.resource.SurfaceRenderTexture

internal data class VideoProbe(val mode:Decoder,val width:Int=0,val height:Int=0)

// Read only the bounded EBML prefix already fetched for codec selection.
// Descend through Segment / Tracks / TrackEntry / Video, skipping binary payloads.
internal fun videoProbe(bytes:ByteArray,count:Int):VideoProbe{
    val mode=decoder(bytes,count)
    fun octet(i:Int)=bytes[i].toInt() and 255
    fun scan(start:Int,end:Int,level:Int):VideoProbe?{
        var pos=start
        var w=0;var h=0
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
            if(level<4&&id==intArrayOf(0x18538067,0x1654ae6b,0xae,0xe0)[level]){
                scan(pos,next,level+1)?.let{return it}
            }else if(level==4&&(id==0xb0||id==0xba)&&size in 1L..4L&&next-pos==size.toInt()){
                var value=0
                for(i in pos until next)value=(value shl 8)+octet(i)
                if(id==0xb0)w=value else h=value
                if(w>0&&h>0)return VideoProbe(mode,w,h)
            }
            pos=next
        }
        return null
    }
    return if(count>=4&&octet(0)==0x1a)scan(0,count,0)?:VideoProbe(mode) else VideoProbe(mode)
}

internal class CinemaTarget(private val video:VideoComponent){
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
        if(w<=0||h<=0)return checkNotNull(current)
        return runCatching{select(VideoProbe(mode,w,h),route)}.getOrElse{
            android.util.Log.e("BanVideo","Cannot resize native output",it)
            checkNotNull(current)
        }
    }
    fun close(){current?.close();current=null}
}
