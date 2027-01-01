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

internal enum class Decoder { SYSTEM, VLC, HI10 }
internal fun decoder(bytes:ByteArray,count:Int):Decoder{
    if(highTen(bytes,count))return Decoder.HI10
    if(count<12)return Decoder.SYSTEM
    // Let libVLC decode surround audio while retaining hardware video decoding.
    val header=String(bytes,0,count,Charsets.ISO_8859_1)
    val surround=when{
        header.startsWith("\u001aE\u00df\u00a3")->listOf("A_EAC3","A_AC3","A_DTS","A_TRUEHD","A_MLP").any{header.contains(it)}
        header.startsWith("ftyp",4)->listOf("ec-3","ac-3","dtsc","dtsh","mlpa").any{header.contains(it)}
        else->false
    }
    return if(surround)Decoder.VLC else Decoder.SYSTEM
}
internal data class Sound(val label:String,val active:Boolean,val choose:()->Boolean)
internal fun audioName(language:String?,codec:String?):String{
    val lang=when(language?.lowercase()){
        "ja","jpn"->"日语"
        "en","eng"->"英语"
        "zh","zho","chi"->"中文"
        "und",null->"未标注"
        else->language
    }
    return listOfNotNull(lang,codec?.removePrefix("audio/")?.uppercase()).joinToString(" · ")
}

internal fun stereoRoute(ctx:Context,source:VideoProbe):VideoProbe{
    // System MediaPlayer has no stereo matrix API. Use our PCM path only when explicitly requested.
    return if(source.mode==Decoder.SYSTEM&&ctx.getSharedPreferences("cinema",0).getBoolean("swapStereo",false))
        source.copy(mode=Decoder.VLC) else source
}

internal suspend fun probeVideo(context:Context,uri:Uri):VideoProbe=withContext(Dispatchers.IO){
    runCatching {
        context.contentResolver.openFileDescriptor(uri,"r")?.use{
            val bytes=ByteArray(65536)
            videoProbe(bytes,android.system.Os.pread(it.fileDescriptor,bytes,0,bytes.size,0L))
        }?:VideoProbe(Decoder.SYSTEM)
    }.getOrDefault(VideoProbe(Decoder.SYSTEM)).let{stereoRoute(context,it)}
}

internal class SoftwareVideo(ctx:Context,private val file:ParcelFileDescriptor,private val hardware:Boolean=false,private val hint:VideoProbe?=null){
    private val engine=LibVLC(ctx.applicationContext,arrayListOf(
        "--no-video-title-show","--no-osd","--avcodec-threads=4","--file-caching=1200","--no-avcodec-corrupted","--no-drop-late-frames",
        "--avcodec-skip-frame=0","--avcodec-skip-idct=0","--no-skip-frames"
    ))
    private val player=Vlc(engine)
    private var output:HeadphoneOutput?=null
    private val app=ctx.applicationContext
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
        val w=if(width>0)width else hint?.width?:0
        val h=if(height>0)height else hint?.height?:0
        if(w>0&&h>0)out.setWindowSize(w,h)
        out.attachViews()
        current=surface
        if(resume>=0){
            Log.i("BanVideo","switch video track=$track resume=$resume playing=$playing")
            if(track>=0)player.setVideoTrack(track) else player.setVideoTrackEnabled(true)
            seek(resume.toLong())
        }
    }
    fun open(surface:Surface,ready:()->Unit,ended:()->Unit,failed:()->Unit,room:Boolean=false,buffer:(Boolean)->Unit={}){
        // Keep channels in listener space. Never let HDMI passthrough choose a surround layout.
        player.setAudioDigitalOutputEnabled(false)
        output=HeadphoneOutput.create(app,player)
        if(output==null)player.setAudioOutputDevice("stereo")
        if(room)output?.mute(true)?:run{player.volume=0}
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
                            if(room)output?.mute(false)?:run{player.volume=100}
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
            media.setHWDecoderEnabled(hardware,false)
            media.addOption(":no-spu")
            media.addOption(":no-video-title-show")
            player.media=media
        }finally{media.release()}
        start()
    }
    fun sounds():List<Sound>{
        val selected=player.audioTrack
        return player.audioTracks.orEmpty().filter{it.id>=0}.map{t->
            val name=t.name.orEmpty().replace("Japanese","日语").replace("English","英语").replace("Chinese","中文")
            Sound(name,t.id==selected){!released && player.setAudioTrack(t.id)}
        }
    }
    fun start(){if(!playing){player.play();playing=true}}
    fun pause(){if(playing){player.pause();playing=false}}
    fun seek(ms:Long){player.setTime(ms,false)}
    fun speed(rate:Float){player.rate=rate}
    fun close(){
        if(released)return
        released=true;player.setEventListener(null)
        output?.stopping=true
        player.stop();player.vlcVout.detachViews();player.release();engine.release();output?.release();file.close()
    }
}

internal class CinemaPlayer {
    private val system=MediaPlayer()
    private var soft:SoftwareVideo?=null
    private lateinit var surface:Surface
    private lateinit var ctx:Context
    private lateinit var source:Uri
    private var mode=Decoder.SYSTEM
    private var hint:VideoProbe?=null
    private val useSoft get()=mode!=Decoder.SYSTEM
    fun sounds():List<Sound> = soft?.sounds()?:run {
        val selected=system.getSelectedTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO)
        system.trackInfo.mapIndexedNotNull{i,t->
            if(t.trackType!=MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO)null else
                Sound(audioName(t.language,t.format?.getString("mime")),selected==i){system.selectTrack(i);true}
        }
    }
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
    suspend fun setDataSource(context:Context,uri:Uri,probe:VideoProbe?=null){
        ctx=context;source=uri
        hint=probe?:probeVideo(context,uri)
        mode=checkNotNull(hint).mode
        if(!useSoft){
            system.setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
                .setSpatializationBehavior(android.media.AudioAttributes.SPATIALIZATION_BEHAVIOR_NEVER).build())
            system.setSurface(surface)
            system.setDataSource(context,uri)
        }
    }
    fun setOnPreparedListener(f:(CinemaPlayer)->Unit){prepared=f}
    fun setOnInfoListener(f:(MediaPlayer,Int,Int)->Boolean){system.setOnInfoListener{p,w,e->f(p,w,e)}}
    fun setOnSeekCompleteListener(f:((CinemaPlayer)->Unit)?){seeked=f}
    fun setOnCompletionListener(f:(CinemaPlayer)->Unit){ended=f}
    fun setOnErrorListener(f:(CinemaPlayer,Int,Int)->Boolean){error=f}
    private fun software(){
        try{
            val fd=checkNotNull(ctx.contentResolver.openFileDescriptor(source,"r"))
            val p=try{SoftwareVideo(ctx,fd,mode==Decoder.VLC,hint)}catch(t:Throwable){fd.close();throw t}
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
