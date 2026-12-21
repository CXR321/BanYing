package dev.cxr

import android.graphics.*
import android.util.Log
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import dev.cxr.byp.banying.*
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class SmoothTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    @Test fun masks(){
        val assets=inst.context.assets
        org.junit.Assume.assumeTrue(assets.list("")!!.contains("stress.ass"))
        val bytes=assets.open("stress.ass").use{it.readBytes()}
        val track=CaptionTrack("stress.ass",android.util.Base64.encodeToString(bytes,2))
        val bmp=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bmp)
        fun fds()=java.io.File("/proc/self/fd").list()?.size?:0
        val before=fds()
        var count=0
        var last=Int.MIN_VALUE
        try{
            for(round in 1..2){
                for(ms in 0..1452000 step 33){
                    val key=track.event(ms)
                    if(key==last)continue
                    last=key
                    count++
                    bmp.eraseColor(0)
                    track.occupiesTop(ms)
                    track.draw(canvas,ms)
                }
                Log.i("SmoothTest","pass=$round changes=$count fds="+fds()+" initial="+before)
            }
            check(count in 1500..66000)
        }finally{track.close();bmp.recycle()}
        check(fds()-before<200)
    }
    @Test fun library(){
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("live")=="yes")
        val ctx=inst.targetContext
        val home=inst.startActivitySync(Intent(ctx,Home::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as Home
        val original=Home::class.java.getDeclaredField("library").apply{isAccessible=true}.get(home) as LibraryWindow
        val room=dev.cxr.duo.Room(ctx,true)
        lateinit var library:LibraryWindow
        inst.runOnMainSync{
            original.pause()
            library=LibraryWindow(home,room,null){}
            home.setContentView(library.web)
        }
        fun js(code:String):String{
            val future=CompletableFuture<String>()
            inst.runOnMainSync{library.web.evaluateJavascript(code){future.complete(it)}}
            return future.get(10,TimeUnit.SECONDS)
        }
        try{
            for(n in 1..60){
                Thread.sleep(300)
                if(js("typeof online!=='undefined'&&online&&data.length>0")=="true")break
            }
            Log.i("SmoothTest",js("[online,data.length,cache.length,document.querySelectorAll('.card').length]"))
            check(js("online&&data.length>0&&side&&picking")=="true")
            val times=mutableListOf<Double>()
            for(n in 1..12){
                times.add(js("(()=>{let t=performance.now();navigateTab("+n%2+");void app.offsetHeight;return performance.now()-t})()").toDouble())
                Thread.sleep(140)
            }
            Log.i("SmoothTest","layoutMs="+times.sorted())
            check(js("(()=>{let i=data.findIndex(a=>a.key==='17839');if(i<0)return true;detail(i);return progress(data[i])==='11/11 ✓'})()")=="true")
            js("d.close();historyList()")
            check(js("d.open&&d.innerText.includes('观看记录')")=="true")
            check(js("(()=>{let grid=app.firstChild;sharing(true);projected(2);return grid===app.firstChild&&hasFilm})()")=="true")
        }finally{room.close();inst.runOnMainSync{home.setContentView(original.web);library.dispose();home.finish()}}
    }
}
