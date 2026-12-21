package dev.cxr.arc

import android.content.Context
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer as Vlc

// AVCDecoderConfigurationRecord in an MKV CodecPrivate or MP4 avcC box.
internal fun highTen(bytes:ByteArray,count:Int):Boolean {
    for(i in 4 until count-10){
        if(bytes[i].toInt()!=1 || bytes[i+1].toInt()!=110 || bytes[i+4].toInt() and 252 !=252)continue
        if(bytes[i+8].toInt() and 31 !=7 || bytes[i+9].toInt()!=110)continue
        if((bytes[i-4]==97.toByte() && bytes[i-3]==118.toByte() && bytes[i-2]==99.toByte() && bytes[i-1]==67.toByte())
            || (3..4).any{bytes[i-it].toInt()==99 && bytes[i-it+1].toInt() and 255==162})return true
    }
    return false
}

internal suspend fun needsSoftware(context:Context,uri:Uri):Boolean=withContext(Dispatchers.IO){
    runCatching {
        context.contentResolver.openFileDescriptor(uri,"r")?.use{
            val bytes=ByteArray(65536)
            highTen(bytes,android.system.Os.pread(it.fileDescriptor,bytes,0,bytes.size,0L))
        }?:false
    }.getOrDefault(false)
}

internal class SoftwareVideo(ctx:Context,private val file:ParcelFileDescriptor){
    private val engine=LibVLC(ctx.applicationContext,arrayListOf(
        "--no-video-title-show","--no-osd","--avcodec-threads=4","--file-caching=1200","--no-avcodec-corrupted","--no-drop-late-frames",
        "--avcodec-skip-frame=0","--avcodec-skip-idct=0","--no-skip-frames"
    ))
    private val player=Vlc(engine)
    private var released=false
    private var started=false
    var playing=false
        private set
    val position get()=player.time.coerceAtLeast(0).toInt()
    val duration get()=player.length.coerceAtLeast(0).toInt()
    var width=0
    var height=0
    var canEnhance=false
        private set
    private var current:Surface?=null
    fun reroute(surface:Surface){
        check(!released && surface.isValid)
        if(current===surface)return
        val out=player.vlcVout
        val track=if(current!=null)player.videoTrack else -1
        val resume=if(current!=null)position else -1
        if(current!=null)out.detachViews()
        current=null
        out.setVideoSurface(surface,null)
        out.setWindowSize(width.takeIf{it>0}?:1920,height.takeIf{it>0}?:1080)
        out.attachViews()
        current=surface
        if(resume>=0){
            Log.i("BanVideo","switch video track=$track resume=$resume playing=$playing")
            if(track>=0)player.setVideoTrack(track) else player.setVideoTrackEnabled(true)
            seek(resume.toLong())
        }
    }
    fun open(surface:Surface,ready:()->Unit,ended:()->Unit,failed:()->Unit,room:Boolean=false,buffer:(Boolean)->Unit={}){
        if(room)player.volume=0
        val out=player.vlcVout
        reroute(surface)
        player.setEventListener{event->
            if(!released)when(event.type){
                Vlc.Event.Playing,Vlc.Event.Vout,Vlc.Event.LengthChanged,Vlc.Event.TimeChanged->{
                    if(!started && duration>0){
                        val video=player.currentVideoTrack
                        if(video!=null && video.width>0 && video.height>0){
                            width=video.width;height=video.height
                            canEnhance=video.frameRateDen<=0 || video.frameRateNum<=30L*video.frameRateDen
                            out.setWindowSize(width,height)
                            started=true
                            Log.i("BanVideo","software video ${width}x$height duration=$duration")
                            ready()
                            if(room)player.volume=100
                        }
                    }
                }
                Vlc.Event.Buffering->if(started)buffer(event.buffering<99.9f)
                Vlc.Event.EndReached->{playing=false;ended()}
                Vlc.Event.EncounteredError->{playing=false;failed()}
            }
        }
        val media=Media(engine,file.fileDescriptor)
        try{
            media.setHWDecoderEnabled(false,false)
            media.addOption(":no-video-title-show")
            player.media=media
        }finally{media.release()}
        start()
    }
    fun start(){if(!playing){player.play();playing=true}}
    fun pause(){if(playing){player.pause();playing=false}}
    fun seek(ms:Long){player.setTime(ms,false)}
    fun speed(rate:Float){player.rate=rate}
    fun close(){
        if(released)return
        released=true;player.setEventListener(null)
        player.stop();player.vlcVout.detachViews();player.release();engine.release();file.close()
    }
}

internal class CinemaPlayer {
    private val system=MediaPlayer()
    private var soft:SoftwareVideo?=null
    private lateinit var surface:Surface
    private lateinit var ctx:Context
    private lateinit var source:Uri
    private var useSoft=false
    private var prepared:((CinemaPlayer)->Unit)?=null
    private var ended:((CinemaPlayer)->Unit)?=null
    private var error:((CinemaPlayer,Int,Int)->Boolean)?=null
    private var seeked:((CinemaPlayer)->Unit)?=null
    val currentPosition get()=soft?.position?:system.currentPosition
    val duration get()=soft?.duration?:system.duration
    val isPlaying get()=soft?.playing?:system.isPlaying
    val videoWidth get()=soft?.width?:system.videoWidth
    val videoHeight get()=soft?.height?:system.videoHeight
    var playbackParams:PlaybackParams
        get()=if(soft!=null)PlaybackParams().allowDefaults() else system.playbackParams
        set(value){soft?.speed(value.speed)?:run{system.playbackParams=value}}
    fun start(){soft?.start()?:system.start()}
    fun pause(){soft?.pause()?:system.pause()}
    fun reset(){soft?.close();soft=null;system.reset();seeked=null;prepared=null;error=null;ended=null}
    fun release(){reset();system.release()}
    fun seekTo(ms:Long,mode:Int){
        val alt=soft
        if(alt==null)system.seekTo(ms,mode) else {alt.seek(ms);seeked?.invoke(this)}
    }
    val viaVlc get()=soft!=null
    val canEnhance get()=soft?.canEnhance ?: runCatching {
        val f=system.trackInfo.firstOrNull{it.trackType==MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO}?.format
        val transfer=f?.getInteger(android.media.MediaFormat.KEY_COLOR_TRANSFER,0)
        transfer!=6 && transfer!=7 && (f?.getInteger(android.media.MediaFormat.KEY_FRAME_RATE,0)?:0)<=30
    }.getOrDefault(false)
    fun reroute(value:Surface){soft?.reroute(value) ?: system.setSurface(value)}
    fun setSurface(value:Surface?){surface=checkNotNull(value)}
    suspend fun setDataSource(context:Context,uri:Uri){
        ctx=context;source=uri
        useSoft=needsSoftware(context,uri)
        if(!useSoft){system.setSurface(surface);system.setDataSource(context,uri)}
    }
    fun setOnPreparedListener(f:(CinemaPlayer)->Unit){prepared=f}
    fun setOnInfoListener(f:(MediaPlayer,Int,Int)->Boolean){system.setOnInfoListener{p,w,e->f(p,w,e)}}
    fun setOnSeekCompleteListener(f:((CinemaPlayer)->Unit)?){seeked=f}
    fun setOnCompletionListener(f:(CinemaPlayer)->Unit){ended=f}
    fun setOnErrorListener(f:(CinemaPlayer,Int,Int)->Boolean){error=f}
    private fun software(){
        try{
            val fd=checkNotNull(ctx.contentResolver.openFileDescriptor(source,"r"))
            val p=try{SoftwareVideo(ctx,fd)}catch(t:Throwable){fd.close();throw t}
            soft=p
            p.open(surface,{prepared?.invoke(this)},{ended?.invoke(this)},{error?.invoke(this,-1,-2)})
        }catch(t:Throwable){Log.e("BanVideo","software open",t);error?.invoke(this,-1,-3)}
    }
    fun prepareAsync(){
        if(useSoft){software();return}
        system.setOnPreparedListener{
            if(it.videoWidth<=0 || it.videoHeight<=0){it.reset();software()}
            else prepared?.invoke(this)
        }
        system.setOnCompletionListener{ended?.invoke(this)}
        system.setOnErrorListener{_,w,e->error?.invoke(this,w,e)?:true}
        system.setOnSeekCompleteListener{seeked?.invoke(this)}
        system.prepareAsync()
    }
}
