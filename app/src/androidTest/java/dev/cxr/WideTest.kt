package dev.cxr

import android.graphics.PixelFormat
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import dev.cxr.arc.AnimeRenderer
import dev.cxr.arc.CinemaPlayer
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Test

class WideTest {
    // Optional silent video-only 1920x804 test fixture, never shipped.
    @Test fun scope() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val ctx=inst.targetContext
        val asset="scope.mkv"
        org.junit.Assume.assumeTrue(asset in inst.context.assets.list("").orEmpty())
        val file=File(ctx.cacheDir,asset)
        val output=ImageReader.newInstance(3840,1608,PixelFormat.RGBA_8888,3)
        val frames=AtomicInteger()
        val done=CompletableFuture<Unit>()
        val ready=CompletableFuture<android.view.Surface>()
        val closed=CompletableFuture<Unit>()
        val renderer=AnimeRenderer(ctx.assets,output.surface,{ready.complete(it)},{},
            {ready.completeExceptionally(it);done.completeExceptionally(it)},{closed.complete(Unit)},804)
        val player=CinemaPlayer()
        output.setOnImageAvailableListener({reader->reader.acquireLatestImage()?.use {
            if(it.width==3840 && it.height==1608 && frames.incrementAndGet()>=48)done.complete(Unit)
        }},Handler(Looper.getMainLooper()))
        renderer.start()
        try{
            inst.context.assets.open(asset).use{src->file.outputStream().use{src.copyTo(it)}}
            player.setSurface(ready.get(6,TimeUnit.SECONDS))
            runBlocking{player.setDataSource(ctx,Uri.fromFile(file))}
            player.setOnPreparedListener{
                if(it.videoWidth==1920 && it.videoHeight==804 && it.canEnhance)it.start()
                else done.completeExceptionally(IllegalStateException("Unexpected format ${it.videoWidth}x${it.videoHeight}"))
            }
            player.setOnErrorListener{_,w,e->done.completeExceptionally(IllegalStateException("$w/$e"))}
            player.prepareAsync()
            done.get(15,TimeUnit.SECONDS)
        }finally{
            player.release()
            renderer.close()
            closed.get(6,TimeUnit.SECONDS)
            output.close()
            file.delete()
        }
    }
}
