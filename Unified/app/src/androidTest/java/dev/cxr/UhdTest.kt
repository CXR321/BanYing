package dev.cxr

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.*
import android.view.PixelCopy
import androidx.test.platform.app.InstrumentationRegistry
import dev.cxr.arc.platform.LaunchActivity
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Test

class UhdTest {
    @Test fun cinema()=play("UhdProbe.mkv")
    @Test fun bands()=play("HdrBands.mkv","SDR")
    @Test fun hlg()=play("HlgProbe.mkv")
    @Test fun hd()=play("HdProbe.mp4")
    @Test fun nativeUhd()=play("UhdProbe.mkv","NATIVE")
    private fun play(name:String,mode:String="AUTO"){
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        org.junit.Assume.assumeTrue(name in inst.context.assets.list("").orEmpty())
        val prefs=ctx.getSharedPreferences("cinema",0)
        val old=prefs.getString("hdrMode",null)
        prefs.edit().putString("hdrMode",mode).commit()
        val file=File(ctx.cacheDir,name)
        var host:LaunchActivity?=null
        try{
            inst.context.assets.open(name).use{src->file.outputStream().use{src.copyTo(it)}}
            val bytes=ByteArray(65536)
            val probe=dev.cxr.arc.videoProbe(bytes,file.inputStream().use{it.read(bytes)})
            if(name=="HlgProbe.mkv")check(probe.transfer==7){probe}
            if(name=="UhdProbe.mkv")check(probe.width==3840&&probe.height==2160&&probe.mode==dev.cxr.arc.Decoder.VLC){probe}
            val h=inst.startActivitySync(Intent(ctx,LaunchActivity::class.java).setData(Uri.fromFile(file))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LaunchActivity
            host=h
            val samples=mutableSetOf<Int>()
            for(i in 1..26){
                Thread.sleep(300)
                val surface=h.videoOutput?:continue
                if(!surface.isValid)continue
                val b=Bitmap.createBitmap(320,180,Bitmap.Config.ARGB_8888)
                val wait=CompletableFuture<Int>()
                PixelCopy.request(surface,b,{wait.complete(it)},Handler(Looper.getMainLooper()))
                if(wait.get(2,TimeUnit.SECONDS)==PixelCopy.SUCCESS){
                    val pixels=IntArray(320*180)
                    b.getPixels(pixels,0,320,0,0,320,180)
                    if(name=="HdrBands.mkv"){
                        val bands=(0..7).map{pixels[90*320+20+it*40] and 255}
                        if(bands.last()>150){
                            android.util.Log.i("BanHDR","gray=$bands")
                            check(bands.zipWithNext().all{it.first<it.second})
                            check(bands[0]<5&&bands[3] in 165..188&&bands[4] in 192..219&&bands[5] in 228..248)
                            b.recycle()
                            return
                        }
                    }
                    if(name!="HdrBands.mkv"&&pixels.toSet().size>64)samples.add(pixels.contentHashCode())
                }
                b.recycle()
                if(samples.size>=6)break
            }
            android.util.Log.i("BanVideo","UHD distinct frames="+samples.size)
            check(samples.size>=6)
        }finally{
            prefs.edit().putString("hdrMode",old).commit()
            inst.runOnMainSync{host?.finish()}
            Thread.sleep(700)
            ctx.getSharedPreferences("localProgress",0).edit().remove(dev.cxr.arc.localKey(Uri.fromFile(file))).commit()
            file.delete()
        }
    }
    @Test fun remote()=roomPlayback(false)
    @Test fun remoteHdr()=roomPlayback(true)
    private fun roomPlayback(native:Boolean){
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val name="UhdProbe.mkv"
        org.junit.Assume.assumeTrue(name in inst.context.assets.list("").orEmpty())
        val file=File(ctx.cacheDir,name)
        val host=dev.cxr.duo.Room(ctx,true).listen()
        val guest=dev.cxr.duo.Room(ctx)
        val output=if(native)android.media.ImageReader.newInstance(3840,2160,android.graphics.ImageFormat.PRIVATE,3,android.hardware.HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)
            else android.media.ImageReader.newInstance(3840,2160,android.graphics.PixelFormat.RGBA_8888,3)
        var gpu:dev.cxr.arc.AnimeRenderer?=null
        val done=CompletableFuture<Unit>()
        val input=CompletableFuture<android.view.Surface>()
        val count=java.util.concurrent.atomic.AtomicInteger()
        val ready=CompletableFuture<Unit>()
        output.setOnImageAvailableListener({r->r.acquireLatestImage()?.use{
            if(count.get()==0)android.util.Log.i("BanHDR","room native=$native format=${it.format} dataspace=${it.dataSpace}")
            if(it.width==3840&&it.height==2160&&(!native ||
                (it.hardwareBuffer?.use{buf->buf.format}==android.hardware.HardwareBuffer.RGBA_1010102 &&
                 android.hardware.DataSpace.getTransfer(it.dataSpace)==android.hardware.DataSpace.TRANSFER_ST2084 &&
                 android.hardware.DataSpace.getStandard(it.dataSpace)==android.hardware.DataSpace.STANDARD_BT2020)))count.incrementAndGet()
        }},Handler(Looper.getMainLooper()))
        lateinit var player:dev.cxr.duo.RoomPlayer
        inst.runOnMainSync{player=dev.cxr.duo.RoomPlayer(ctx)}
        try{
            inst.context.assets.open(name).use{src->file.outputStream().use{src.copyTo(it)}}
            guest.join(host.invite)
            Thread.sleep(600)
            host.publish(Uri.fromFile(file))
            for(i in 1..40){if(guest.film!=null)break;Thread.sleep(100)}
            val stream=dev.cxr.duo.RemoteMovie(guest,checkNotNull(guest.film))
            kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.Main){
                val info=player.probe(null,stream)
                check(info.width==3840&&info.height==2160&&info.transfer==6){info}
                gpu=dev.cxr.arc.AnimeRenderer(ctx.assets,output.surface,{input.complete(it)},{},
                    {input.completeExceptionally(it);ready.completeExceptionally(it)},{done.complete(Unit)},info.height,info,native)
                gpu!!.start()
                val surface=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){input.get(5,TimeUnit.SECONDS)}
                player.open(surface,null,stream,info,{w,h->
                    if(w==3840&&h==2160){player.start();ready.complete(Unit)}
                    else ready.completeExceptionally(IllegalStateException("unexpected resolution"))
                },{},{},{ready.completeExceptionally(it)})
            }
            ready.get(16,TimeUnit.SECONDS)
            for(i in 1..50){if(count.get()>=30)break;Thread.sleep(100)}
            inst.runOnMainSync{
                android.util.Log.i("BanVideo","remote UHD frames="+count.get()+" audio="+player.sounds().size)
                check(player.sounds().any{it.active})
            }
            check(count.get()>=30)
        }finally{
            inst.runOnMainSync{player.release()}
            gpu?.let{it.close();done.get(5,TimeUnit.SECONDS)}
            guest.close();host.close();output.close();file.delete()
        }
    }
}
