package dev.cxr.duo

import android.content.Context
import android.net.Uri
import android.os.*
import android.view.Surface
import com.pico.spatial.core.ecs.Entity
import dev.cxr.arc.SoftwareVideo
import dev.cxr.arc.probeVideo
import dev.cxr.arc.videoProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Expose the room's random access stream to the same software decoder used by the solo cinema.
private fun RemoteMovie.descriptor(ctx:Context):ParcelFileDescriptor{
    val worker=HandlerThread("RoomVideoRead").apply{start()}
    try{
        return ctx.getSystemService(android.os.storage.StorageManager::class.java).openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY,object:ProxyFileDescriptorCallback(){
                override fun onGetSize()=this@descriptor.size
                override fun onRead(offset:Long,size:Int,data:ByteArray):Int{
                    if(offset>=onGetSize())return 0
                    return try{readAt(offset,data,0,size).also{check(it>0)}}
                    catch(e:Exception){throw android.system.ErrnoException("read",android.system.OsConstants.EIO,e)}
                }
                override fun onRelease(){worker.quitSafely()}
            },Handler(worker.looper))
    }catch(e:Exception){worker.quitSafely();throw e}
}

internal class RoomPlayer(private val context:Context):Playback{
    private val normal=ScreenPlayer(context)
    private var soft:SoftwareVideo?=null
    override val currentPosition get()=soft?.position?:normal.currentPosition
    override val duration get()=soft?.duration?:normal.duration
    override val isPlaying get()=soft?.playing?:normal.isPlaying
    override fun start(){soft?.start()?:normal.start()}
    override fun pause(){soft?.pause()?:normal.pause()}
    override fun speed(value:Float){soft?.speed(value)?:normal.speed(value)}
    override fun seek(ms:Int){soft?.seek(ms.toLong())?:normal.seek(ms)}
    val viaVlc get()=soft!=null
    val canEnhance get()=soft?.canEnhance ?: normal.canEnhance
    fun reroute(surface:Surface){soft?.reroute(surface) ?: normal.reroute(surface)}
    suspend fun probe(uri:Uri?,movie:RemoteMovie?)=if(movie==null)probeVideo(context,requireNotNull(uri))
        else withContext(Dispatchers.IO){
            val bytes=ByteArray(65536)
            dev.cxr.arc.stereoRoute(context,videoProbe(bytes,movie.readAt(0,bytes,0,bytes.size)))
        }
    suspend fun open(surface:Surface,uri:Uri?,movie:RemoteMovie?,source:dev.cxr.arc.VideoProbe,prepared:(Int,Int)->Unit,
        buffer:(Boolean)->Unit,ended:()->Unit,failed:(Exception)->Unit){
        val useSoftware=source.mode
        if(useSoftware==dev.cxr.arc.Decoder.SYSTEM){normal.open(surface,uri,movie,prepared,buffer,ended,failed);return}
        val fd=movie?.descriptor(context)?:checkNotNull(context.contentResolver.openFileDescriptor(requireNotNull(uri),"r"))
        val p=try{SoftwareVideo(context,fd,useSoftware==dev.cxr.arc.Decoder.VLC,source)}catch(t:Throwable){fd.close();throw t}
        soft=p
        p.open(surface,{
            p.pause()
            prepared(p.width,p.height)
            buffer(false)
        },ended,{failed(java.io.IOException("Software playback failed"))},true,buffer)
    }
    fun sounds()=soft?.sounds()?:normal.sounds()
    fun reset(){soft?.close();soft=null;normal.reset()}
    fun release(){soft?.close();soft=null;normal.release()}
}