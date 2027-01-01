package dev.cxr.duo

import android.content.Context
import android.media.MediaFormat
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import android.net.Uri
import android.view.Surface
import androidx.media3.common.*
import androidx.media3.datasource.*
import androidx.media3.exoplayer.*
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.io.IOException

interface Playback {
    val currentPosition:Int
    val duration:Int
    val isPlaying:Boolean
    fun start()
    fun pause()
    fun seek(ms:Int)
    fun speed(value:Float)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class PeerData(private val movie:RemoteMovie):BaseDataSource(true){
    private var offset=0L
    private var left=0L
    private var address:Uri?=null
    override fun getUri()=address
    override fun open(spec:DataSpec):Long {
        transferInitializing(spec)
        offset=spec.position
        if(offset>movie.size)throw IOException("Beyond movie")
        left=movie.size-offset
        if(spec.length>=0)left=minOf(left,spec.length)
        address=spec.uri
        transferStarted(spec)
        return left
    }
    override fun read(buffer:ByteArray,start:Int,length:Int):Int{
        if(length==0)return 0
        if(left==0L)return C.RESULT_END_OF_INPUT
        val n=movie.readAt(offset,buffer,start,minOf(left,length.toLong()).toInt())
        if(n<=0)throw IOException("Movie interrupted")
        offset+=n;left-=n;bytesTransferred(n)
        return n
    }
    override fun close(){
        if(address!=null){address=null;transferEnded()}
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ScreenPlayer(context:Context):Playback {
    // Matroska may omit maxInputSize. On PICO the FLAC decoder then defaults
    // to 32 KiB, too small for 24-bit multichannel frames after a quiet intro.
    private val exo=ExoPlayer.Builder(context,object:DefaultRenderersFactory(context){
        override fun getCodecAdapterFactory():MediaCodecAdapter.Factory{
            val factory=super.getCodecAdapterFactory()
            return MediaCodecAdapter.Factory{config->
                if(config.format.sampleMimeType==MimeTypes.AUDIO_FLAC){
                    val format=config.mediaFormat
                    val key=MediaFormat.KEY_MAX_INPUT_SIZE
                    format.setInteger(key,maxOf(format.getInteger(key,0),256*1024))
                }
                factory.createAdapter(config)
            }
        }
    }).setLoadControl(
        // A 50 s lookahead can exceed 150 MiB in a high-bitrate scene.
        // Bound queued samples independently of the PC page cache. Preserve
        // time-based buffering for lighter scenes without overriding the cap.
        DefaultLoadControl.Builder()
            .setTargetBufferBytes((Runtime.getRuntime().maxMemory()/4)
                .coerceIn(16L shl 20,48L shl 20).toInt())
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
    ).setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .setSpatializationBehavior(android.media.AudioAttributes.SPATIALIZATION_BEHAVIOR_NEVER).build(),false)
        .build().apply{
            trackSelectionParameters=trackSelectionParameters.buildUpon().setMaxAudioChannelCount(2).build()
        }
    private var listener:Player.Listener?=null
    internal fun sounds()=exo.currentTracks.groups.filter{it.type==C.TRACK_TYPE_AUDIO}.flatMap{group->
        (0 until group.length).map{i->
            val f=group.getTrackFormat(i)
            val label=dev.cxr.arc.audioName(f.language,f.sampleMimeType)
            dev.cxr.arc.Sound(label,group.isTrackSelected(i)){
                if(!group.isTrackSupported(i))false else{
                    exo.trackSelectionParameters=exo.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup,i)).build()
                    true
                }
            }
        }
    }
    override val currentPosition get()=exo.currentPosition.toInt()
    override val duration get()=exo.duration.coerceIn(0,Int.MAX_VALUE.toLong()).toInt()
    override val isPlaying get()=exo.playWhenReady
    override fun start()=exo.play()
    override fun pause()=exo.pause()
    override fun speed(value:Float)=exo.setPlaybackSpeed(value)
    override fun seek(ms:Int)=exo.seekTo(ms.toLong())
    val canEnhance get()=exo.videoFormat?.let{f->
        val transfer=f.colorInfo?.colorTransfer
        f.frameRate<=30.1f && transfer!=6 && transfer!=7
    }==true
    fun reroute(surface:Surface){exo.setVideoSurface(surface)}
    fun open(surface:Surface,uri:Uri?,movie:RemoteMovie?,prepared:(Int,Int)->Unit,
             buffer:(Boolean)->Unit,ended:()->Unit,failed:(Exception)->Unit){
        exo.setVideoSurface(surface)
        if(movie==null)exo.setMediaItem(MediaItem.fromUri(requireNotNull(uri)))
        else exo.setMediaSource(ProgressiveMediaSource.Factory(DataSource.Factory{PeerData(movie)})
            .createMediaSource(MediaItem.fromUri("peer://movie/stream")))
        listener=object:Player.Listener{
            var loaded=false
            override fun onPlaybackStateChanged(state:Int){
                when(state){
                    Player.STATE_READY->{
                        if(!loaded){
                            loaded=true
                            val format=exo.videoFormat
                            prepared(format?.width?:0,format?.height?:0)
                        }
                        buffer(false)
                    }
                    Player.STATE_BUFFERING->if(loaded)buffer(true)
                    Player.STATE_ENDED->ended()
                }
            }
            override fun onPlayerError(error:PlaybackException)=failed(error)
        }.also{exo.addListener(it)}
        exo.prepare()
    }
    fun reset(){
        listener?.let{exo.removeListener(it)};listener=null
        exo.pause();exo.stop();exo.clearMediaItems();exo.setPlaybackSpeed(1f)
    }
    fun release(){
        listener?.let{exo.removeListener(it)}
        exo.release()
    }
}
