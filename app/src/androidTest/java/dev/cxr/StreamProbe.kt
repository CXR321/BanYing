package dev.cxr

import android.net.Uri
import android.system.Os
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import java.security.MessageDigest

class StreamProbe {
    @Test fun ranges(){
        val args=InstrumentationRegistry.getArguments()
        val id=args.getString("videoId")
        org.junit.Assume.assumeNotNull(id)
        val size=args.getString("length")!!.toLong()
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val uri=Uri.parse("content://dev.cxr.byp.banying.progress/stream/$id/$size")
        val bytes=ByteArray(1048576)
        val hash=MessageDigest.getInstance("SHA-256")
        ctx.contentResolver.openFileDescriptor(uri,"r")!!.use{fd->
            Thread.sleep(7000)
            for(start in listOf(0,600,180)){
                val times=mutableListOf<Long>()
                for(i in 0 until 18){
                    val begin=System.nanoTime()
                    var done=0
                    while(done<bytes.size){
                        val n=Os.pread(fd.fileDescriptor,bytes,done,bytes.size-done,(start+i)*1048576L+done)
                        check(n>0)
                        done+=n
                    }
                    times.add((System.nanoTime()-begin)/1000000)
                    hash.update(bytes)
                    Thread.sleep(240)
                }
                Log.i("StreamProbe","start=$start latencyMs=$times")
            }
        }
        Log.i("StreamProbe","sha256="+hash.digest().joinToString(""){"%02x".format(it)})
    }

    @Test fun playback(){
        val args=InstrumentationRegistry.getArguments()
        val id=args.getString("videoId")
        org.junit.Assume.assumeNotNull(id)
        val size=args.getString("length")!!.toLong()
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val uri=Uri.parse("content://dev.cxr.byp.banying.progress/stream/$id/$size")
        val fd=ctx.contentResolver.openFileDescriptor(uri,"r")!!
        val reader=android.media.ImageReader.newInstance(1920,1080,android.graphics.PixelFormat.RGBX_8888,4)
        val stamps=java.util.concurrent.ConcurrentLinkedQueue<Long>()
        reader.setOnImageAvailableListener({it.acquireLatestImage()?.use{stamps.add(android.os.SystemClock.elapsedRealtime())}},android.os.Handler(android.os.Looper.getMainLooper()))
        lateinit var video:dev.cxr.arc.SoftwareVideo
        val ready=java.util.concurrent.CountDownLatch(1)
        val failed=java.util.concurrent.atomic.AtomicBoolean()
        Thread.sleep(7000)
        inst.runOnMainSync{
            video=dev.cxr.arc.SoftwareVideo(ctx,fd)
            val f=video.javaClass.getDeclaredField("player").apply{isAccessible=true}
            (f.get(video) as org.videolan.libvlc.MediaPlayer).volume=0
            video.open(reader.surface,{ready.countDown()},{},{failed.set(true)})
        }
        try{
            check(ready.await(20,java.util.concurrent.TimeUnit.SECONDS))
            val longRun=args.getString("soak")=="true"
            for(t in if(longRun)listOf(args.getString("target")?.toInt()?:1120000) else listOf(1135000,250000,875000,635000,1350000)){
                val begin=android.os.SystemClock.elapsedRealtime()
                inst.runOnMainSync{video.seek(t.toLong())}
                val interval=if(longRun)args.getString("duration")?.toLong()?:135000L else 18000L
                Thread.sleep(interval)
                val frames=stamps.filter{it>=begin+1500}
                val gaps=frames.zipWithNext{a,b->b-a}
                Log.i("StreamProbe","seek=$t last="+video.position+" first="+(frames.firstOrNull()?.minus(begin))+" frames="+frames.size+" maxGap="+gaps.maxOrNull()+" gapsOver120="+gaps.count{it>120})
                check(!failed.get()&&frames.size>interval/1000*18&&kotlin.math.abs(video.position-t-interval)<2500&&gaps.none{it>250})
            }
        }finally{
            inst.runOnMainSync{video.close()}
            reader.close()
        }
    }
}
