package dev.cxr

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import dev.cxr.arc.PanShot
import dev.cxr.byp.banying.PanLink
import dev.cxr.duo.*
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Test

/** No playback history, temporary media file, microphone or disk canvas. */
class CanvasTest {
    // Draw the relayed image on the same EGL renderer, without a movie
    // soundtrack, a persistent file or an entry in the user's watch history.
    private fun render(bytes:ByteArray,shot:PanShot,movie:RemoteMovie){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val out=android.media.ImageReader.newInstance(3840,2160,android.graphics.PixelFormat.RGBA_8888,3)
        val draws=java.util.concurrent.atomic.AtomicInteger()
        val started=CompletableFuture<android.view.Surface>()
        val inst=InstrumentationRegistry.getInstrumentation()
        lateinit var player:ScreenPlayer
        fun main(block:()->Unit)=inst.runOnMainSync(block)
        main{
            player=ScreenPlayer(ctx)
            // Keep the real room player silent without modifying headset volume.
            val field=ScreenPlayer::class.java.getDeclaredField("exo").apply{isAccessible=true}
            (field.get(player) as androidx.media3.common.Player).volume=0f
        }
        val failed=java.util.concurrent.atomic.AtomicReference<Throwable?>()
        val closed=CompletableFuture<Unit>()
        out.setOnImageAvailableListener({it.acquireLatestImage()?.use{draws.incrementAndGet()}},
            android.os.Handler(android.os.Looper.getMainLooper()))
        val renderer=dev.cxr.arc.AnimeRenderer(ctx.assets,out.surface,{started.complete(it)},{},
            {failed.set(it);started.completeExceptionally(it)},{closed.complete(Unit)})
        try{
            renderer.start()
            val surface=started.get(6,TimeUnit.SECONDS)
            val prepared=CompletableFuture<Boolean>()
            main{
                player.open(surface,null,movie,{w,h->prepared.complete(w==1920 && h==1080 && player.canEnhance)},
                    {},{},{prepared.completeExceptionally(it)})
            }
            check(prepared.get(20,TimeUnit.SECONDS)){"Unsupported stream"}
            main{player.seek(shot.start.toInt()-1200);player.start()}
            renderer.canvas(shot,checkNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size)))
            val start=android.os.SystemClock.elapsedRealtime()
            val full=InstrumentationRegistry.getArguments().getString("fullShot")=="yes"
            val until=if(full)shot.end+150 else shot.start+1000
            var before=-1
            while(true){
                var ms=0
                main{ms=player.currentPosition}
                if(ms>=until)break
                check(android.os.SystemClock.elapsedRealtime()-start<20000){"seek stalled at $ms"}
                if(ms>=shot.start && before<0)before=draws.get()
                renderer.tick(ms,1f)
                Thread.sleep(22)
            }
            main{player.pause();renderer.tick(player.currentPosition,0f)}
            Thread.sleep(350)
            val count=draws.get()
            Thread.sleep(160)
            val span=if(full)shot.end-shot.start else 1000.0
            check(failed.get()==null && before>0 && count-before>=span*.035 && count-before<=span*.052+4 && count==draws.get()){"frames=$count before=$before error=${failed.get()}"}
            renderer.canvas(null,null)
            main{player.start()}
            Thread.sleep(750)
            check(draws.get()>count+4)
            android.util.Log.i("BanPan","relayed frames over ${span}ms=${count-before} paused=true original resumed=true")
        }finally{
            main{player.release()}
            renderer.close()
            closed.get(5,TimeUnit.SECONDS)
            out.setOnImageAvailableListener(null,null);out.close()
        }
    }
    @Test fun movieStart(){
        val args=InstrumentationRegistry.getArguments()
        val start=args.getString("startMs")?.toInt()?:0
        val owner=args.getString("owner")=="yes"
        val src=args.getString("movieSource")
        org.junit.Assume.assumeNotNull(src)
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val host=Room(ctx,true).listen()
        val guest=Room(ctx)
        val out=android.media.ImageReader.newInstance(1920,804,android.graphics.ImageFormat.PRIVATE,4)
        val frames=java.util.concurrent.atomic.AtomicInteger()
        out.setOnImageAvailableListener({it.acquireLatestImage()?.use{frames.incrementAndGet()}},
            android.os.Handler(android.os.Looper.getMainLooper()))
        val done=CompletableFuture<Unit>()
        var player:ScreenPlayer?=null
        fun main(block:()->Unit)=inst.runOnMainSync(block)
        try{
            guest.join(host.invite)
            Thread.sleep(800)
            host.publish(Uri.parse(src),resumeSec=start/1000)
            for(i in 1..60){if(guest.film!=null)break;Thread.sleep(100)}
            val f=checkNotNull(guest.film)
            val movie=RemoteMovie(guest,f)
            loadTimeline(guest,f)
            main{
                val p=ScreenPlayer(ctx)
                player=p
                val field=p.javaClass.getDeclaredField("exo").apply{isAccessible=true}
                (field.get(p) as androidx.media3.common.Player).volume=0f
                p.open(out.surface,if(owner)Uri.parse(src) else null,if(owner)null else movie,{_,_->
                    if(start>0)p.seek(start)
                    p.start()
                },{},{done.completeExceptionally(Exception("early end"))},{done.completeExceptionally(it)})
            }
            val vm=Runtime.getRuntime()
            var peak=0L
            var startFrames=-1
            for(i in 1..115){
                Thread.sleep(1000)
                var ms=0
                main{ms=player!!.currentPosition}
                if(startFrames<0 && ms>=start)startFrames=frames.get()
                peak=maxOf(peak,vm.totalMemory()-vm.freeMemory())
                if(i%5==0)android.util.Log.i("DuoProbe","owner=$owner ms=$ms frames=${frames.get()} peakMiB=${peak shr 20} limitMiB=${vm.maxMemory() shr 20}")
                if(done.isDone)done.get()
                if(ms>=start+47000 && startFrames>=0 && frames.get()-startFrames>800)return
            }
            error("stalled")
        }finally{main{player?.release()};guest.close();host.close();out.close()}
    }

    @Test fun streamAndRelay(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val args=InstrumentationRegistry.getArguments()
        val src=args.getString("panSource")
        org.junit.Assume.assumeNotNull(src)
        val uri=Uri.parse(src)
        val ms=checkNotNull(args.getString("panMs")).toInt()
        val people=args.getString("people")=="yes"
        val id=uri.pathSegments[1]
        var index=byteArrayOf()
        for(i in 1..20){
            index=runCatching{PanLink.fetch(ctx,id,"index.json",ms)}.getOrDefault(byteArrayOf())
            if(index.isNotEmpty())break
            Thread.sleep(600)
        }
        val expected=PanShot.parse(index,true).first{it.people==people}
        if(people)check(PanShot.parse(index,false).none{it.key==expected.key})
        val host=Room(ctx,true).listen()
        val guest=Room(ctx)
        try{
            guest.join(host.invite)
            Thread.sleep(500)
            val from=if(people)guest else host
            val to=if(people)host else guest
            from.publish(uri,resumeSec=ms/1000)
            for(i in 1..60){if(to.film!=null && from.film!=null)break;Thread.sleep(100)}
            val movie=RemoteMovie(to,checkNotNull(to.film))
            check(movie.hasCanvasSource)
            val meta=movie.canvas("index.json",ms)
            check(PanShot.parse(meta,people).any{it.key==expected.key})
            val image=CompletableFuture.supplyAsync{movie.canvas(expected.key+".png",ms)}
            val block=ByteArray(262144)
            var pages=0
            while(!image.isDone && pages<100){
                check(movie.readAt(pages*block.size.toLong(),block,0,block.size)==block.size)
                from.send("1:T 1 ${ms+pages} 1 1 1")
                pages++
                Thread.sleep(130)
            }
            val bytes=image.get(42,TimeUnit.SECONDS)
            check(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}==expected.key)
            render(bytes,expected,movie)
            check(pages>0 && to.connected && from.connected && to.nextControl()!=null)
            android.util.Log.i("BanPan","verified people=$people bytes=${bytes.size} mediaPages=$pages")
        }finally{guest.close();host.close()}
    }
}
