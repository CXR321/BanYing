package dev.cxr

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import dev.cxr.arc.SoftwareVideo
import dev.cxr.arc.HeadphoneOutput
import org.junit.Test
import java.io.File

class ChannelTest{
    @Test fun stereo(){
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val prefs=ctx.getSharedPreferences("cinema",0)
        val old=prefs.getBoolean("swapStereo",false)
        val name="ChannelProbe.mkv"
        org.junit.Assume.assumeTrue(name in inst.context.assets.list("").orEmpty())
        val f=File(ctx.cacheDir,name)
        val st=android.graphics.SurfaceTexture(false)
        val surface=android.view.Surface(st)
        var player:SoftwareVideo?=null
        try{
            inst.context.assets.open(name).use{src->f.outputStream().use{src.copyTo(it)}}
            prefs.edit().putBoolean("swapStereo",false).apply()
            val packets=java.util.concurrent.LinkedBlockingQueue<Int>()
            inst.runOnMainSync{
                val p=SoftwareVideo(ctx,ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY),true)
                player=p
                p.open(surface,{},{},{packets.offer(-1)})
                val out=p.javaClass.getDeclaredField("output").apply{isAccessible=true}.get(p) as HeadphoneOutput
                out.mute(true)
                out.channelProbe={samples,n->
                    var l=0;var r=0
                    for(i in 0 until n step 2){l+=kotlin.math.abs(samples[i].toInt());r+=kotlin.math.abs(samples[i+1].toInt())}
                    if(l+r>100)packets.offer(if(l>r*5)1 else if(r>l*5)2 else 0)
                }
            }
            fun checkChannel(expected:Int){
                packets.clear()
                val counts=List(5){packets.poll(1,java.util.concurrent.TimeUnit.SECONDS)}
                android.util.Log.i("FilmCheck","expected=$expected channels=$counts")
                check(counts.all{it==expected})
            }
            checkChannel(1)
            prefs.edit().putBoolean("swapStereo",true).apply()
            Thread.sleep(150)
            checkChannel(2)
            inst.runOnMainSync{player!!.pause();player!!.seek(4000);player!!.start()}
            Thread.sleep(600)
            checkChannel(1)
            prefs.edit().putBoolean("swapStereo",false).apply()
            Thread.sleep(150)
            checkChannel(2)
        }finally{
            inst.runOnMainSync{player?.close()}
            prefs.edit().putBoolean("swapStereo",old).commit()
            surface.release();st.release();f.delete()
        }
    }
}
