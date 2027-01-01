package dev.cxr.arc

import android.content.Context
import android.media.*
import android.util.Log
import com.sun.jna.*
import org.videolan.libvlc.MediaPlayer as Vlc

// LibVLC's legacy AudioTrack constructor cannot opt out of Android spatialization.
// Receive its timed, downmixed S16 stereo PCM and own the final AudioTrack instead.
internal class HeadphoneOutput private constructor(private val context:Context){
    interface Play:Callback {fun invoke(opaque:Pointer?,samples:Pointer,count:Int,pts:Long)}
    interface Timed:Callback {fun invoke(opaque:Pointer?,pts:Long)}
    interface Api:Library {
        fun libvlc_audio_set_callbacks(mp:Pointer,play:Play,pause:Timed,resume:Timed,flush:Timed,drain:Callback?,opaque:Pointer?)
        fun libvlc_audio_set_format(mp:Pointer,format:String,rate:Int,channels:Int)
        fun libvlc_clock():Long
    }
    companion object{
        private val api by lazy{Native.load("vlc",Api::class.java)}
        fun create(ctx:Context,player:Vlc):HeadphoneOutput?{
            val out=runCatching{HeadphoneOutput(ctx.applicationContext)}.getOrNull()?:return null
            return try{
                val mp=Pointer(player.instance)
                api.libvlc_audio_set_format(mp,"S16N",48000,2)
                api.libvlc_audio_set_callbacks(mp,out.play,out.pause,out.resume,out.flush,null,null)
                out
            }catch(e:Throwable){Log.w("FilmAudio","VLC default output",e);out.release();null}
        }
    }
    private val track=AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_NEVER).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(maxOf(19200,AudioTrack.getMinBufferSize(48000,AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_16BIT)))
        .build()
    @Volatile var stopping=false
    private var buffer=ShortArray(8192)
    private var first=true
    private var written=0L
    private val prefs=context.getSharedPreferences("cinema",0)
    @Volatile internal var channelProbe:((ShortArray,Int)->Unit)?=null
    fun mute(value:Boolean){track.setVolume(if(value)0f else 1f)}
    private val play=object:Play{
        override fun invoke(opaque:Pointer?,samples:Pointer,count:Int,pts:Long){
            if(stopping||count !in 1..96000)return
            val size=count*2
            if(buffer.size<size)buffer=ShortArray(size)
            samples.read(0,buffer,0,size)
            val lastSwap=prefs.getBoolean("swapStereo",false)
            if(lastSwap){
                for(i in 0 until size step 2){val v=buffer[i];buffer[i]=buffer[i+1];buffer[i+1]=v}
            }
            channelProbe?.invoke(buffer,size)
            // Pace against VLC's presentation clock, accounting for queued frames.
            val ahead=pts-api.libvlc_clock()
            val queued=(written-(track.playbackHeadPosition.toLong() and 0xffffffffL)).coerceIn(0,48000)
            val delayMs=(ahead/1000-queued/48-25).coerceIn(0,250)
            if(delayMs>2)Thread.sleep(delayMs)
            if(stopping)return
            if(track.playState!=AudioTrack.PLAYSTATE_PLAYING)track.play()
            var offset=0
            val deadline=android.os.SystemClock.elapsedRealtime()+count*1000L/48000+250
            while(!stopping&&offset<size&&android.os.SystemClock.elapsedRealtime()<deadline){
                val n=track.write(buffer,offset,size-offset,AudioTrack.WRITE_NON_BLOCKING)
                if(n<0){Log.w("FilmAudio","write error $n");return}
                if(n==0){Thread.sleep(3);continue}
                offset+=n;written+=n/2
            }
            if(first){Log.i("FilmAudio","stereo PCM frames=$count aheadUs=$ahead");first=false}
        }
    }
    private val pause=object:Timed{override fun invoke(opaque:Pointer?,pts:Long){track.pause()}}
    private val resume=object:Timed{override fun invoke(opaque:Pointer?,pts:Long){if(!stopping)track.play()}}
    private val flush=object:Timed{override fun invoke(opaque:Pointer?,pts:Long){track.pause();track.flush();written=0}}
    fun release(){stopping=true;track.release()}
}
