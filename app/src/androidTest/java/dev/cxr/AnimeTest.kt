package dev.cxr

import android.content.Intent
import android.graphics.Bitmap
import android.media.*
import android.net.Uri
import android.os.*
import android.view.PixelCopy
import androidx.test.platform.app.InstrumentationRegistry
import dev.cxr.arc.platform.LaunchActivity
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Test

class AnimeTest {
    val inst=InstrumentationRegistry.getInstrumentation()
    val ctx=inst.targetContext
    private fun silentClip(file:File,uri:Uri){
        if(uri.toString()=="hi10"){
            inst.context.assets.open("hi10.mkv").use{src->file.outputStream().use{src.copyTo(it)}}
            file.inputStream().use{val bytes=ByteArray(65536);check(dev.cxr.arc.highTen(bytes,it.read(bytes)))}
            return
        }
        val reader=MediaExtractor()
        try{
            reader.setDataSource(ctx,uri,null)
            val track=(0 until reader.trackCount).first{reader.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/")==true}
            val format=reader.getTrackFormat(track)
            check(format.getInteger(MediaFormat.KEY_WIDTH)==1920 && format.getInteger(MediaFormat.KEY_HEIGHT)==1080)
            val writer=MediaMuxer(file.path,MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try{
                reader.selectTrack(track)
                val out=writer.addTrack(format)
                writer.start()
                val buf=ByteBuffer.allocateDirect(8*1024*1024)
                val info=MediaCodec.BufferInfo()
                while(reader.sampleTime>=0){
                    val n=reader.readSampleData(buf,0)
                    if(n<0)break
                    info.set(0,n,reader.sampleTime,reader.sampleFlags and 1)
                    writer.writeSampleData(out,buf,info)
                    reader.advance()
                }
                writer.stop()
            }finally{writer.release()}
        }finally{reader.release()}
    }
    @Test fun shared(){
        val args=InstrumentationRegistry.getArguments()
        val src=args.getString("sample")
        org.junit.Assume.assumeNotNull(src)
        val file=File.createTempFile("sr-room-",if(src=="hi10")".mkv" else ".mp4",ctx.cacheDir)
        val uri=Uri.fromFile(file)
        val prefs=ctx.getSharedPreferences("cinema",0)
        val old=prefs.getBoolean("anime4k",false)
        val room=dev.cxr.duo.Room(ctx,true).listen()
        val guest=dev.cxr.duo.Room(ctx)
        var host:dev.cxr.duo.platform.LaunchActivity?=null
        try{
            silentClip(file,Uri.parse(src))
            prefs.edit().putBoolean("anime4k",true).commit()
            guest.join(room.invite)
            Thread.sleep(500)
            room.publish(uri,resumeSec=3)
            dev.cxr.duo.Room.active=room
            val h=inst.startActivitySync(Intent(ctx,dev.cxr.duo.platform.LaunchActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as dev.cxr.duo.platform.LaunchActivity
            host=h
            val key=checkNotNull(room.film).id
            fun step(){
                guest.send("$key:R 1")
                Thread.sleep(300)
            }
            repeat(24){step()}
            check(room.connected)
            val t=checkNotNull(guest.nextControl())
            android.util.Log.i("BanAnime4K","room state $t")
            check(t.substringAfter(":T ").split(" ")[1].toInt()>5000)
            inst.runOnMainSync{checkNotNull(h.command).invoke("anime")}
            // VLC may need to decode from a preceding keyframe before sync advances.
            val before=t.substringAfter(":T ").split(" ")[1].toInt()
            var after=before
            for(i in 1..16){
                step()
                val msg=guest.nextControl()?:continue
                after=msg.substringAfter(":T ").split(" ")[1].toInt()
                if(after>before+500)break
            }
            android.util.Log.i("BanAnime4K","room after restore $after")
            check(after>before+500 && room.connected)
        }finally{
            inst.runOnMainSync{host?.finish()}
            Thread.sleep(600)
            room.close();guest.close()
            prefs.edit().putBoolean("anime4k",old).commit()
            ctx.getSharedPreferences("localProgress",0).edit().remove(dev.cxr.arc.localKey(uri)).commit()
            file.delete()
        }
    }
    @Test fun cinema(){
        val args=InstrumentationRegistry.getArguments()
        val src=args.getString("sample")
        org.junit.Assume.assumeNotNull(src)
        val file=File.createTempFile("sr-",if(src=="hi10")".mkv" else ".mp4",ctx.cacheDir)
        val uri=Uri.fromFile(file)
        val prefs=ctx.getSharedPreferences("cinema",0)
        val old=prefs.getBoolean("anime4k",false)
        var host:LaunchActivity?=null
        try{
            silentClip(file,Uri.parse(src))
            prefs.edit().putBoolean("anime4k",false).commit()
            val h=inst.startActivitySync(Intent(ctx,LaunchActivity::class.java).setData(uri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("sec",args.getString("sec")?.toInt()?:6)) as LaunchActivity
            host=h
            fun action(cmd:String){inst.runOnMainSync{checkNotNull(h.command).invoke(cmd)}}
            fun output():android.view.Surface?{
                var value:android.view.Surface?=null
                inst.runOnMainSync{value=h.videoOutput}
                return value
            }
            fun snapshot(name:String):Bitmap{
                val b=Bitmap.createBitmap(3840,2160,Bitmap.Config.ARGB_8888)
                val wait=CompletableFuture<Int>()
                PixelCopy.request(checkNotNull(output()),b,{wait.complete(it)},Handler(Looper.getMainLooper()))
                check(wait.get(5,TimeUnit.SECONDS)==0)
                if(name=="original" || name=="enhanced")File(ctx.getExternalFilesDir(null),"sr-"+name+".png").outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}
                return b
            }
            Thread.sleep(3500)
            val initial=checkNotNull(output())
            action("anime")
            for(i in 0..50){Thread.sleep(140);if(output()!==initial)break}
            check(output()!==initial){"4K output not bound"}
            Thread.sleep(args.getString("hold")?.toLong()?:5200L)
            action("play")
            Thread.sleep(650)
            val enhanced=snapshot("enhanced")
            action("anime")
            Thread.sleep(550)
            val original=snapshot("original")
            check(!enhanced.sameAs(original))
            action("anime")
            Thread.sleep(550)
            val again=snapshot("again")
            check(enhanced.sameAs(again))
            enhanced.recycle();original.recycle();again.recycle()
            action("play")
            Thread.sleep(600)
            action("forward")
            Thread.sleep(1400)
            action("anime")
            Thread.sleep(1000)
            check(output()===initial)
            val restored=snapshot("restored")
            Thread.sleep(900)
            val later=snapshot("later")
            check(!restored.sameAs(later)){"Direct playback frozen after restore"}
            restored.recycle();later.recycle()
        }finally{
            inst.runOnMainSync{host?.finish()}
            Thread.sleep(800)
            prefs.edit().putBoolean("anime4k",old).commit()
            ctx.getSharedPreferences("localProgress",0).edit().remove(dev.cxr.arc.localKey(uri)).commit()
            file.delete()
        }
    }
}
